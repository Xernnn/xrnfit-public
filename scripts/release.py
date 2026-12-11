#!/usr/bin/env python3
"""Publishes xrnfit's release APK to the owner's hub server. The app finds it there within the hour
(or when it's opened), downloads and checks it, says "Update ready", and installs it on a tap in
Me, so an update needs no cable.

    python3 scripts/release.py            build, check and publish
    python3 scripts/release.py --check    everything up to the upload, which it leaves out

It stops at the first thing wrong, before anything reaches the server:

- the checkout must be on main with nothing uncommitted: what is built is what the folders hold;
- the server must not already have this versionCode or a later one. Nothing is bumped here: bump
  versionCode and versionName in app/build.gradle.kts in a commit of their own first;
- the APK must be signed by the certificate pinned in the config ("signer"), the one the xrnfit on
  the phone carries, or Android refuses the update. The release build is signed with the laptop's
  debug key in ~/.android, which this script points Gradle at (ANDROID_USER_HOME): Gradle's own
  default is another folder, with another key the phone would refuse;
- the APK may ask for the permissions in ALLOWED_PERMISSIONS and no others, so one a library
  brings along doesn't reach the phone unseen. A permission added on purpose goes in there too.

Reads ~/.config/xrnfit/release.json, which never enters the repo:

    { "server": "https://<host>/<hub path>", "ssh": ["<ssh host>", "<another way in>"],
      "signer": "<SHA-256 of the installed xrnfit's signing certificate>",
      "dir": "<the hub's data folder on the server>/update/xrnfit" }

"dir" is relative to the ssh login's home and defaults to xrnhub/data/update/xrnfit. The first ssh
host that answers is used. The APK goes up first and app.json last, each written beside its name and
moved into place, so the phone never hears of a file that isn't whole. The hub serves them at
/api/xrnfit/update, behind the login.
"""
import argparse
import hashlib
import json
import os
import re
import shlex
import subprocess
import sys
import urllib.error
import urllib.request

REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
GRADLE = os.path.join(REPO, "app", "build.gradle.kts")
MANIFEST = os.path.join(REPO, "app", "src", "main", "AndroidManifest.xml")
APK_DIR = os.path.join(REPO, "app", "build", "outputs", "apk", "release")
# The lock every Gradle build on this laptop takes (the worktrees' folder beside the checkouts), so a
# release never runs a second build beside another session's: two at once overran its memory.
GRADLE_LOCK = os.path.join(os.path.dirname(REPO), ".wt", ".gradle.lock")
CONFIG = os.path.join(os.path.expanduser("~"), ".config", "xrnfit", "release.json")
RELEASE_BRANCH = "main"
PACKAGE = "com.xern.xrnfit"
DEFAULT_DIR = "xrnhub/data/update/xrnfit"
UPDATE_PATH = "/api/xrnfit/update"
SAFE_DIR = re.compile(r"[A-Za-z0-9._/-]+")

# What the release APK asks for: the manifest's, and the one androidx.core adds for its receivers.
ALLOWED_PERMISSIONS = frozenset({
    "android.permission.INTERNET",
    "android.permission.ACCESS_NETWORK_STATE",
    "android.permission.RECEIVE_BOOT_COMPLETED",
    "android.permission.POST_NOTIFICATIONS",
    "android.permission.WAKE_LOCK",
    "android.permission.REQUEST_INSTALL_PACKAGES",
    "android.permission.health.READ_STEPS",
    "android.permission.health.READ_HEART_RATE",
    "android.permission.health.READ_RESTING_HEART_RATE",
    "android.permission.health.READ_SLEEP",
    "android.permission.health.READ_WEIGHT",
    "android.permission.health.WRITE_WEIGHT",
    "android.permission.health.WRITE_STEPS",
    "android.permission.health.WRITE_HEART_RATE",
    "android.permission.health.WRITE_RESTING_HEART_RATE",
    "android.permission.health.WRITE_SLEEP",
    "android.permission.health.READ_OXYGEN_SATURATION",
    "android.permission.health.WRITE_OXYGEN_SATURATION",
    "android.permission.health.READ_DISTANCE",
    "android.permission.health.WRITE_DISTANCE",
    "android.permission.health.READ_ACTIVE_CALORIES_BURNED",
    "android.permission.health.WRITE_ACTIVE_CALORIES_BURNED",
    "android.permission.health.READ_HEALTH_DATA_IN_BACKGROUND",
    "android.permission.BLUETOOTH_CONNECT",
    "android.permission.REQUEST_OBSERVE_COMPANION_DEVICE_PRESENCE",
    "android.permission.REQUEST_COMPANION_RUN_IN_BACKGROUND",
    "android.permission.REQUEST_COMPANION_START_FOREGROUND_SERVICES_FROM_BACKGROUND",
    "android.permission.FOREGROUND_SERVICE",
    "android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE",
    "android.permission.READ_PHONE_STATE",
    "android.permission.READ_CALL_LOG",
    "android.permission.READ_CONTACTS",
    "android.permission.ANSWER_PHONE_CALLS",
    f"{PACKAGE}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
})


class Refused(Exception):
    """Why this isn't released."""


def tree_refusals(git):
    """Why the checkout isn't one to release from; empty if it is. `git(*args)` returns git's output."""
    out = []
    branch = git("rev-parse", "--abbrev-ref", "HEAD").strip()
    if branch != RELEASE_BRANCH:
        out.append(f"on {branch}, not {RELEASE_BRANCH}")
    changed = git("status", "--porcelain").strip()
    if changed:
        out.append(f"not committed:\n{changed}")
    return out


def pinned_signer(text):
    """The config's "signer" as apksigner prints a SHA-256: lower case hex, no colons."""
    signer = str(text or "").lower().replace(":", "").strip()
    if not re.fullmatch(r"[0-9a-f]{64}", signer):
        raise Refused(f'{CONFIG} needs "signer": the SHA-256 of the installed xrnfit\'s signing certificate')
    return signer


def read_config(doc):
    """(server, ssh hosts, signer, remote dir) from release.json's contents."""
    if not isinstance(doc, dict):
        raise Refused(f"{CONFIG} must hold a JSON object")
    server = str(doc.get("server") or "").rstrip("/")
    hosts = doc.get("ssh")
    hosts = [hosts] if isinstance(hosts, str) else hosts
    if not re.match(r"https://[^/]+", server):
        raise Refused(f'{CONFIG} needs "server": the hub\'s https address')
    if not isinstance(hosts, list) or not hosts or not all(isinstance(h, str) and h for h in hosts):
        raise Refused(f'{CONFIG} needs "ssh": the server\'s ssh host, or a list of ways in')
    folder = str(doc.get("dir") or DEFAULT_DIR).strip("/")
    if not SAFE_DIR.fullmatch(folder) or ".." in folder.split("/"):
        raise Refused(f'{CONFIG}\'s "dir" must be a plain path under the ssh login\'s home')
    return server, hosts, pinned_signer(doc.get("signer")), folder


def version_code(gradle_text):
    match = re.search(r"\bversionCode\s*=\s*(\d+)", gradle_text)
    if not match:
        raise Refused(f"no versionCode in {GRADLE}")
    return int(match[1])


def check_newer(code, live):
    """Refuses a build the phone wouldn't take: the server's release has this versionCode or later."""
    live_code = live.get("versionCode") if isinstance(live, dict) else None
    if isinstance(live_code, int) and live_code >= code:
        raise Refused(
            f"the server already has build {live_code} ({live.get('versionName', '?')}), and this is {code}: "
            "bump versionCode and versionName in app/build.gradle.kts in a commit of their own, then run this again"
        )


def signer_of(apksigner_output):
    """The first signer's certificate SHA-256 from `apksigner verify --print-certs`, or None."""
    match = re.search(r"certificate SHA-256 digest: ([0-9a-f]{64})", apksigner_output)
    return match[1] if match else None


def check_signer(cert, signer):
    """Unchecked is as bad as wrong: a build signed with Gradle's other debug key once reached
    `adb install`, which refused it as an incompatible update."""
    if not cert:
        raise Refused("couldn't read the APK's signer to check it against the pinned one")
    if cert != signer:
        raise Refused(f"the APK is signed by {cert}, not the installed xrnfit's {signer}: the phone would refuse it")


def asked_permissions(aapt2_output):
    """What `aapt2 dump permissions` says the APK asks for (uses-permission lines only)."""
    return re.findall(r"uses-permission(?:-sdk-23)?: name='([^']+)'", aapt2_output)


def manifest_permissions(manifest_text):
    """The uses-permission names in the app's own AndroidManifest.xml."""
    return re.findall(r'<uses-permission(?:-sdk-23)?\s+android:name="([^"]+)"', manifest_text)


def check_permissions(asked, allowed=ALLOWED_PERMISSIONS):
    extra = sorted(set(asked) - set(allowed))
    if extra:
        raise Refused(f"the APK asks for {', '.join(extra)}, which xrnfit hasn't asked for before: "
                      "if that's meant, add it to ALLOWED_PERMISSIONS in scripts/release.py in its own commit")


def release_doc(apk, code, name):
    """app.json: what the app reads before downloading the APK it names."""
    return {
        "versionCode": code,
        "versionName": name,
        "apk": f"xrnfit-{code}.apk",
        "size": len(apk),
        "sha256": hashlib.sha256(apk).hexdigest(),
    }


def build_tools():
    """The newest build-tools of the SDK local.properties (or ANDROID_HOME) names."""
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    try:
        with open(os.path.join(REPO, "local.properties"), encoding="utf-8") as f:
            for line in f:
                if line.startswith("sdk.dir="):
                    sdk = line.split("=", 1)[1].strip()
    except OSError:
        pass
    if not sdk or not os.path.isdir(os.path.join(sdk, "build-tools")):
        raise Refused("no Android SDK: set sdk.dir in local.properties or ANDROID_HOME")
    versions = sorted(os.listdir(os.path.join(sdk, "build-tools")),
                      key=lambda v: [int(p) if p.isdigit() else 0 for p in re.split(r"[.-]", v)])
    return os.path.join(sdk, "build-tools", versions[-1])


def gradle_command(*tasks):
    """./gradlew for `tasks` under the shared Gradle lock (flock waits for a build that holds it),
    leaving no daemon behind: Gradle's and Kotlin's once held 8 GB of a laptop's memory."""
    return ["flock", GRADLE_LOCK, "./gradlew", "--no-daemon", "-Pkotlin.compiler.execution.strategy=in-process", *tasks]


def gradle_env(environ, home):
    """Gradle's environment: the debug key in ~/.android, the one the installed xrnfit is signed with."""
    return dict(environ, ANDROID_USER_HOME=environ.get("ANDROID_USER_HOME") or os.path.join(home, ".android"))


def run(args, **kw):
    return subprocess.run(args, check=True, capture_output=True, text=True, **kw).stdout


def first_host(hosts):
    for host in hosts:
        ok = subprocess.run(["ssh", "-o", "BatchMode=yes", "-o", "ConnectTimeout=10", host, "true"],
                            capture_output=True).returncode == 0
        if ok:
            return host
    raise Refused(f"none of {', '.join(hosts)} answers over ssh")


def main(argv=None):
    p = argparse.ArgumentParser(description="Publish xrnfit's release APK to the hub server.")
    p.add_argument("--check", action="store_true", help="build and check, but upload nothing")
    args = p.parse_args(argv)

    refusals = tree_refusals(lambda *a: run(["git", "-C", REPO, *a]))
    if refusals:
        raise Refused("\n".join(refusals))
    try:
        with open(CONFIG, encoding="utf-8") as f:
            config = json.load(f)
    except OSError:
        raise Refused(f"""no {CONFIG}. Create it with the hub's address, its ssh host and the installed xrnfit's
signing certificate (apksigner verify --print-certs on the APK it was installed from):
  {{ "server": "https://<host>/<hub path>", "ssh": ["<ssh host>"], "signer": "<SHA-256>" }}""") from None
    server, hosts, signer, folder = read_config(config)
    host = first_host(hosts)
    remote = shlex.quote(folder)

    def ssh(command, data=None):
        return subprocess.run(["ssh", "-o", "BatchMode=yes", host, command], input=data, check=True,
                              capture_output=True).stdout

    with open(GRADLE, encoding="utf-8") as f:
        code = version_code(f.read())
    live_text = ssh(f"cat {remote}/app.json 2>/dev/null || true").decode().strip()
    check_newer(code, json.loads(live_text) if live_text else None)

    os.makedirs(os.path.dirname(GRADLE_LOCK), exist_ok=True)
    subprocess.run(gradle_command(":app:assembleRelease"), cwd=REPO, env=gradle_env(os.environ, os.path.expanduser("~")),
                   check=True)
    with open(os.path.join(APK_DIR, "output-metadata.json"), encoding="utf-8") as f:
        built = json.load(f)["elements"][0]
    if built["versionCode"] != code:
        raise Refused(f"built versionCode {built['versionCode']}, expected {code}")
    apk_file = os.path.join(APK_DIR, built["outputFile"])
    tools = build_tools()
    check_signer(signer_of(run([os.path.join(tools, "apksigner"), "verify", "--print-certs", apk_file])), signer)
    check_permissions(asked_permissions(run([os.path.join(tools, "aapt2"), "dump", "permissions", apk_file])))
    badging = run([os.path.join(tools, "aapt2"), "dump", "badging", apk_file])
    if f"package: name='{PACKAGE}'" not in badging:
        raise Refused(f"the APK isn't {PACKAGE}")
    with open(apk_file, "rb") as f:
        apk = f.read()
    doc = release_doc(apk, code, built["versionName"])
    print(f"{doc['apk']}: {len(apk) / 1048576:.1f} MB, version {doc['versionName']} ({code}), signed by {signer}")
    if args.check:
        print("--check: nothing uploaded")
        return

    ssh(f"mkdir -p {remote}")
    name = shlex.quote(doc["apk"])
    ssh(f"cat > {remote}/{name}.part && mv {remote}/{name}.part {remote}/{name}", apk)
    ssh(f"cat > {remote}/app.json.part && mv {remote}/app.json.part {remote}/app.json",
        (json.dumps(doc, indent=2) + "\n").encode())
    ssh(f'cd {remote} && for f in xrnfit-*.apk; do [ "$f" = {name} ] || rm -f "$f"; done')

    # Without the login it must say 401: the route is there, and guarded.
    try:
        urllib.request.urlopen(server + UPDATE_PATH, timeout=20)
        status = 200
    except urllib.error.HTTPError as e:
        status = e.code
    if status != 401:
        raise Refused(f"uploaded, but {server}{UPDATE_PATH} answered {status} without the login, not 401: "
                      "is the hub server with the xrnfit update routes deployed?")
    print(f"published {doc['versionName']} ({code}). xrnfit says Update ready within the hour, or when it's opened.")


if __name__ == "__main__":
    try:
        main()
    except Refused as e:
        sys.exit(f"Not released: {e}")
    except subprocess.CalledProcessError as e:
        said = e.stderr.decode(errors="replace") if isinstance(e.stderr, bytes) else e.stderr or ""
        sys.exit(f"Not released: {' '.join(map(str, e.cmd[:3]))} failed\n{said}".rstrip())
