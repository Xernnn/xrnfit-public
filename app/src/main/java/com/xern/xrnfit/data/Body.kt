/*
 * Body composition the way the Renpho (QN) scale and its app work it out.
 *
 * Body fat is the scale's own: it works the figure out on the scale, from the impedance it measures
 * and the profile xrnfit sends it (sex, age, height), and sends it with the final weight. A weighing
 * that came without it (every one saved before 0.7.0) gets the same algorithm here, QingNiu's
 * "0x04", which reproduces the scale's figure to the tenth (checked against a captured weighing). The
 * coefficients are renpho-escs20m's (https://github.com/ronnnnnnnnnnnnn/renpho-escs20m,
 * body_metrics.py, MIT), as openScale uses them too (RenphoBodyComposition.kt, GPL-3.0).
 *
 * Water, skeletal muscle, bone, protein and basal metabolism follow from body fat with the same
 * project's regressions, as the scale's app derives them. Visceral fat is bodymiscale's rating
 * (https://github.com/dckiller51/bodymiscale, GPL-3.0) and metabolic age the Mi Fit formula: the
 * scale's app doesn't publish its own for those two.
 */
package com.xern.xrnfit.data

import kotlin.math.floor
import kotlin.math.pow

enum class Sex { MALE, FEMALE }

data class Person(val heightCm: Int, val age: Int, val sex: Sex)

data class Composition(
    val bmi: Double,
    val fatPercent: Double,
    val fatKg: Double,
    val leanKg: Double,
    val muscleKg: Double,
    val skeletalPercent: Double,
    val waterPercent: Double,
    val proteinPercent: Double,
    val boneKg: Double,
    val visceral: Double,
    val bmr: Double,
    val metabolicAge: Double,
)

/** Round half up to [digits] places, as the scale's figures are. */
private fun round(x: Double, digits: Int): Double {
    val scale = 10.0.pow(digits)
    return floor(x * scale + 0.5) / scale
}

private fun plausible(p: Person) = p.heightCm in 100..250 && p.age in 5..110

/**
 * Body fat in percent as the scale works it out (algorithm 0x04, not the athlete curve): a line in
 * BMI and age, less 500 / impedance. Null without an impedance or a plausible profile.
 */
fun scaleFat(weight: Double, impedance: Double, p: Person): Double? {
    if (weight <= 0 || impedance <= 0 || !plausible(p)) return null
    val bmi = weight / (p.heightCm / 100.0).pow(2)
    val fat = if (p.sex == Sex.MALE) 1.524 * bmi + 0.103 * p.age - 21.992 else 1.545 * bmi + 0.097 * p.age - 12.689
    return round(fat - 500.0 / impedance, 1).coerceIn(1.0, 60.0)
}

/** Everything the scale's app shows, from the weight and the body fat; [impedance] adds metabolic age. */
fun composition(weight: Double, fat: Double, p: Person, impedance: Double? = null): Composition? {
    if (weight <= 0 || !fat.isFinite() || fat <= 0 || !plausible(p)) return null
    val male = p.sex == Sex.MALE
    val h = p.heightCm.toDouble()
    val fatKg = weight * fat / 100
    val softLeanPercent = round(if (male) 94.992 - 0.94969 * fat else 93.988 - 0.93960 * fat, 1).coerceIn(0.0, 100.0)
    val softLeanKg = round(weight * softLeanPercent / 100, 2).coerceIn(3.75, 110.0)
    val bone = round(weight - softLeanKg - fatKg, 2).coerceIn(1.0, 7.0)
    val metabolic = impedance?.takeIf { it > 0 }?.let { imp ->
        if (male) {
            h * -0.7471 + weight * 0.9161 + p.age * 0.4184 + imp * 0.0517 + 54.2267
        } else {
            h * -1.1165 + weight * 1.5784 + p.age * 0.4615 + imp * 0.0415 + 83.2548
        }.coerceIn(15.0, 80.0)
    }
    return Composition(
        bmi = weight / (h / 100).pow(2),
        fatPercent = fat,
        fatKg = fatKg,
        leanKg = (weight - fatKg).coerceIn(5.0, 200.0),
        muscleKg = weight - bone - fatKg,
        skeletalPercent = round(if (male) 64.713 - 0.65508 * fat else 58.390 - 0.58654 * fat, 1).coerceIn(17.5, 70.0),
        waterPercent = round(if (male) 72.202 - 0.72223 * fat else 68.651 - 0.68725 * fat, 1).coerceIn(20.0, 80.0),
        proteinPercent = round(if (male) 22.787 - 0.22735 * fat else 25.340 - 0.30245 * fat, 1).coerceIn(5.0, 24.0),
        boneKg = bone,
        visceral = visceralFat(weight, h, p.age, male),
        bmr = round(if (male) 372.7023 + 430.9015 * bone else 370.5818 + 359.6167 * bone, 0).coerceIn(900.0, 2500.0),
        metabolicAge = metabolic ?: Double.NaN,
    )
}

private fun visceralFat(w: Double, h: Double, age: Int, male: Boolean): Double {
    val v = if (male) {
        if (h < w * 1.6 + 63.0) {
            age * 0.15 + (w * 305.0 / ((h * 0.0826 * h - h * 0.4) + 48.0) - 2.9)
        } else {
            age * 0.15 + (w * (h * -0.0015 + 0.765) - h * 0.143) - 5.0
        }
    } else {
        if (w <= h * 0.5 - 13.0) {
            age * 0.07 + (w * (h * -0.0024 + 0.691) - h * 0.027) - 10.5
        } else {
            age * 0.07 + (w * 500.0 / ((h * 1.45 + h * 0.1158 * h) - 120.0) - 6.0)
        }
    }
    return v.coerceIn(1.0, 50.0)
}

/**
 * The old scale app's own figures for a weighing, as the importer kept them, in the same shape.
 * Its export had no impedance, so these can't be worked out again; a figure it didn't give is NaN.
 */
fun compositionFromApp(kg: Double, body: Map<String, Double>): Composition? {
    val fat = body["fat"] ?: return null
    val nan = Double.NaN
    val fatKg = body["fatKg"] ?: (kg * fat / 100)
    return Composition(
        bmi = body["bmi"] ?: nan,
        fatPercent = fat,
        fatKg = fatKg,
        leanKg = body["fatFreeKg"] ?: (kg - fatKg),
        muscleKg = body["muscleKg"] ?: nan,
        skeletalPercent = body["skeletalPercent"] ?: nan,
        waterPercent = body["waterPercent"] ?: nan,
        proteinPercent = body["proteinPercent"] ?: nan,
        boneKg = body["boneKg"] ?: nan,
        visceral = body["visceral"] ?: nan,
        bmr = body["bmr"] ?: nan,
        metabolicAge = body["metabolicAge"] ?: nan,
    )
}

/** The body fat a weighing reads: the scale's own when it sent one, else worked out from its impedance. */
fun fatOf(w: Weighing, person: Person?): Double? =
    w.body?.get("fat") ?: w.impedance?.let { imp -> person?.let { scaleFat(w.kg, imp, it) } }

/**
 * A weighing's figures, and whether they're the old scale app's (true) or follow from the scale's
 * body fat (false). The old app's whole panel, brought by the importer, is shown as it was.
 */
fun bodyOf(w: Weighing, person: Person?): Pair<Composition, Boolean>? {
    val body = w.body
    if (body != null && body.keys.any { it != "fat" }) return compositionFromApp(w.kg, body)?.let { it to true }
    val fat = fatOf(w, person) ?: return null
    if (person != null) composition(w.kg, fat, person, w.impedance)?.let { return it to false }
    return compositionFromApp(w.kg, mapOf("fat" to fat))?.let { it to false }
}

/** How a figure compares with the usual range for the person, as the scale apps label it. */
enum class Band(val label: String) { LOW("Low"), STANDARD("Standard"), HIGH("High"), VERY_HIGH("Very high") }

private fun bandOf(v: Double, low: Double, high: Double, veryHigh: Double = Double.MAX_VALUE): Band = when {
    v < low -> Band.LOW
    v < high -> Band.STANDARD
    v < veryHigh -> Band.HIGH
    else -> Band.VERY_HIGH
}

/** Where body fat stops being Low and where it starts being High, by sex. */
fun fatEdges(sex: Sex): Pair<Double, Double> = if (sex == Sex.MALE) 11.0 to 22.0 else 21.0 to 31.0

fun fatBand(fat: Double, sex: Sex): Band = if (sex == Sex.MALE) bandOf(fat, 11.0, 22.0, 27.0) else bandOf(fat, 21.0, 31.0, 36.0)
fun bmiBandOf(bmi: Double): Band = bandOf(bmi, 18.5, 25.0, 30.0)
fun visceralBand(v: Double): Band = bandOf(v, 0.0, 10.0, 15.0)
fun waterBand(w: Double, sex: Sex): Band = if (sex == Sex.MALE) bandOf(w, 50.0, 66.0) else bandOf(w, 45.0, 61.0)
fun proteinBand(p: Double): Band = bandOf(p, 16.0, 20.1)
fun metabolicBand(metabolicAge: Double, age: Int): Band = if (metabolicAge <= age) Band.STANDARD else Band.HIGH
