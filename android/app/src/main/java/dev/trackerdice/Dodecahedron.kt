package dev.trackerdice

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

internal data class Vector3(val x: Double, val y: Double, val z: Double) {
    operator fun plus(other: Vector3) = Vector3(x + other.x, y + other.y, z + other.z)
    operator fun times(scale: Double) = Vector3(x * scale, y * scale, z * scale)
    fun dot(other: Vector3) = x * other.x + y * other.y + z * other.z
    fun cross(other: Vector3) = Vector3(
        y * other.z - z * other.y,
        z * other.x - x * other.z,
        x * other.y - y * other.x,
    )
    fun normalized(): Vector3 = this * (1.0 / sqrt(dot(this)))
}

internal data class Rotation(val w: Double, val x: Double, val y: Double, val z: Double) {
    companion object {
        val identity = Rotation(1.0, 0.0, 0.0, 0.0)

        fun around(axis: Vector3, radians: Double): Rotation {
            val halfAngle = radians / 2.0
            val vector = axis.normalized() * sin(halfAngle)
            return Rotation(cos(halfAngle), vector.x, vector.y, vector.z)
        }

        fun between(from: Vector3, to: Vector3): Rotation {
            val dot = from.dot(to).coerceIn(-1.0, 1.0)
            if (dot < -1.0 + 1e-8) {
                val reference = if (abs(from.x) < 0.9) Vector3(1.0, 0.0, 0.0) else Vector3(0.0, 1.0, 0.0)
                return around(from.cross(reference), PI)
            }
            val axis = from.cross(to)
            return Rotation(1.0 + dot, axis.x, axis.y, axis.z).normalized()
        }
    }

    operator fun times(other: Rotation) = Rotation(
        w * other.w - x * other.x - y * other.y - z * other.z,
        w * other.x + x * other.w + y * other.z - z * other.y,
        w * other.y - x * other.z + y * other.w + z * other.x,
        w * other.z + x * other.y - y * other.x + z * other.w,
    )

    fun normalized(): Rotation {
        val length = sqrt(w * w + x * x + y * y + z * z)
        return Rotation(w / length, x / length, y / length, z / length)
    }

    fun rotate(vector: Vector3): Vector3 {
        val axis = Vector3(x, y, z)
        val twiceCross = axis.cross(vector) * 2.0
        return vector + twiceCross * w + axis.cross(twiceCross)
    }

    fun interpolateTo(other: Rotation, fraction: Double): Rotation {
        val sign = if (w * other.w + x * other.x + y * other.y + z * other.z < 0) -1 else 1
        val a = 1.0 - fraction
        val b = fraction * sign
        return Rotation(
            w * a + other.w * b,
            x * a + other.x * b,
            y * a + other.y * b,
            z * a + other.z * b,
        ).normalized()
    }

    fun isSameOrientation(other: Rotation): Boolean =
        abs(w * other.w + x * other.x + y * other.y + z * other.z) > 1.0 - 1e-10
}

internal data class DieFace(val number: Int, val normal: Vector3, val vertices: List<Vector3>) {
    val textXAxis: Vector3
        get() {
            // The shell model rotates the numbers 90 degrees in each face's local plane.
            if (abs(normal.z) >= 0.9) return Vector3(0.0, 1.0, 0.0)
            return Vector3(0.0, 0.0, 1.0).cross(normal).normalized()
        }

    val textYAxis: Vector3
        get() = normal.cross(textXAxis)
}

internal object Dodecahedron {
    private val up = Vector3(0.0, 0.0, 1.0)
    private val normals = (1..12).map { number ->
        when (number) {
            1 -> up
            12 -> up * -1.0
            else -> {
                val upper = number <= 6
                val tilt = if (upper) atan2(2.0, 1.0) else PI - atan2(2.0, 1.0)
                val index = if (upper) number - 2 else 11 - number
                val direction = (if (upper) PI else 0.0) + index * 2.0 * PI / 5.0
                Vector3(sin(tilt) * cos(direction), sin(tilt) * sin(direction), cos(tilt))
            }
        }
    }

    val faces: List<DieFace> = normals.mapIndexed { index, normal ->
        val vertices = mutableListOf<Vector3>()
        for (j in normals.indices) {
            for (k in j + 1 until normals.size) {
                if (j == index || k == index) continue
                val b = normals[j]
                val c = normals[k]
                val determinant = normal.dot(b.cross(c))
                if (abs(determinant) < 1e-8) continue
                val point = (b.cross(c) + c.cross(normal) + normal.cross(b)) * (1.0 / determinant)
                if (normals.all { it.dot(point) <= 1.0 + 1e-8 } &&
                    vertices.none { (it + point * -1.0).dot(it + point * -1.0) < 1e-12 }
                ) {
                    vertices += point
                }
            }
        }
        val reference = if (abs(normal.z) < 0.9) up else Vector3(1.0, 0.0, 0.0)
        val xAxis = reference.cross(normal).normalized()
        val yAxis = normal.cross(xAxis)
        DieFace(index + 1, normal, vertices.sortedBy { atan2(it.dot(yAxis), it.dot(xAxis)) })
    }

    val radius: Double = faces.first().vertices.maxOf { sqrt(it.dot(it)) }

    fun frontFace(rotation: Rotation): Int =
        faces.maxBy { rotation.rotate(it.normal).z }.number

    fun orientToFace(rotation: Rotation, face: Int): Rotation =
        (Rotation.between(rotation.rotate(normals[face - 1]), up) * rotation).normalized()

    fun makeFaceUpright(rotation: Rotation, face: Int): Rotation {
        val textXAxis = rotation.rotate(faces[face - 1].textXAxis)
        val angle = -atan2(textXAxis.y, textXAxis.x)
        return (Rotation.around(up, angle) * rotation).normalized()
    }
}
