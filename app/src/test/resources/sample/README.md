Made-up files in the formats of the real ones, written by `tools/make_samples.py`; don't edit them
by hand. None of it is anyone's data: the days, the night, the weighing and the scale's address
(00:00:5E:00:53:01, from RFC 7042's documentation range) are invented. Times are Sydney time
(UTC+11 in March, UTC+10 in July).

`watch/`: Redmi Watch 5 Active activity files: 7-byte file id, pad byte, body, CRC-32, named as
Gadgetbridge names them (local start time, type, subtype, detail, version).
- `20260314T180512_00_00_00_v3.bin`
- `20260314T180512_00_00_01_v5.bin`
- `20260314T182001_00_00_00_v3.bin`
- `20260314T182001_00_00_01_v5.bin`
- `20260314T200017_00_06_00_v1.bin`
- `20260314T200140_00_06_00_v1.bin`
- `20260315T064700_00_08_00_v2.bin`
- `20260315T073100_00_08_00_v2.bin`
- `20260315T075230_00_06_00_v1.bin`
- `20260702T000000_00_00_00_v3.bin`
- `20260702T000000_00_00_01_v5.bin`

What they hold, which the tests check:
- 2026-03-14 18:20:01, daily details v3: 200 minutes; steps 41 @ 18:27:01, 63 @ 18:35:01, 58 @ 18:36:01,
  12 @ 19:48:01, 35 @ 20:40:01, 27 @ 20:41:01; heart rate 81 @ 18:32:01, 66 @ 19:20:01, 70 @ 19:55:01,
  74 @ 19:56:01, 92 @ 20:30:01, 88 @ 20:31:01, 64 @ 21:10:01; SpO2 96 @ 20:00:01, 98 @ 20:50:01, 95 @ 21:00:01;
  stress 42 @ 20:01:01, 18 @ 21:15:01.
- Its daily summary v5: 236 steps, resting heart rate 68, heart rate 64 to 92,
  SpO2 95 to 98, each extreme stamped at the end of its minute.
- 2026-03-14 18:05:12: two minutes with nothing measured, and a summary of zeros.
- 2026-07-02 00:00:00 (UTC+10), daily details v3 and summary v5: 300 minutes, a walk from
  03:20 to 03:49.
- Manual samples v1 (header e0, as the watch writes them): SpO2 96 at 20:00:17, stress 42 at
  20:01:40, heart rate 71 at 07:52:30 the next morning.
- Sleep details v2: in bed 23:05:20, up 06:47:20 (280 min light, 120 deep, 55 REM, 7 awake),
  then the same night again up to 07:31:20 with 22 more minutes awake and 22 light. No heart-rate
  series (the watch writes none); an SpO2 series and packets the parser steps over.

`qn-weighing.jsonl`: one weighing on a QN scale, logged as the capture tool logs one. With the
handshake's default profile (a man of 33, 172 cm, openScale's) the scale's final frame carries
78.45 kg, impedances 512 and 510 ohms, and body fat 20.8%, which is what xrnfit's formula works
out for that weighing.
