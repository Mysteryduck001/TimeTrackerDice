package dev.trackerdice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin

class DodecahedronTest {
    @Test
    fun allFacesArePentagonsAndCanBeRotatedToTheFront() {
        assertEquals(12, Dodecahedron.faces.size)
        Dodecahedron.faces.forEach { face ->
            assertEquals(5, face.vertices.size)
            val rotated = Dodecahedron.orientToFace(Rotation.identity, face.number).rotate(face.normal)
            assertEquals(0.0, rotated.x, 1e-8)
            assertEquals(0.0, rotated.y, 1e-8)
            assertEquals(1.0, rotated.z, 1e-8)
            assertTrue(face.vertices.all { kotlin.math.abs(face.normal.dot(it) - 1.0) < 1e-8 })
        }
    }

    @Test
    fun dragRotationAndSettlingCanBringAnyFaceToTheFront() {
        val dragged = (
            Rotation.around(Vector3(0.0, 1.0, 0.0), 0.7) *
                Rotation.around(Vector3(1.0, 0.0, 0.0), -0.5)
            ).normalized()
        assertTrue(dragged.rotate(Dodecahedron.faces[0].normal).z < 0.9)
        Dodecahedron.faces.forEach { face ->
            val target = Dodecahedron.orientToFace(dragged, face.number)
            val halfway = dragged.interpolateTo(target, 0.5)
            val halfwayNormal = halfway.rotate(face.normal)
            assertEquals(1.0, halfwayNormal.dot(halfwayNormal), 1e-8)
            assertEquals(face.number, Dodecahedron.frontFace(target))
            assertEquals(1.0, target.rotate(face.normal).z, 1e-8)
        }
    }

    @Test
    fun opposingFaceNumbersAddUpToThirteen() {
        Dodecahedron.faces.forEach { face ->
            val opposite = Dodecahedron.faces[12 - face.number]
            assertEquals(-1.0, face.normal.dot(opposite.normal), 1e-8)
        }
    }

    @Test
    fun numberOrientationsMatchThePrintedShell() {
        val faceAngles = listOf(
            0.0 to 0.0,
            63.435 to 180.0, 63.435 to 252.0, 63.435 to 324.0,
            63.435 to 396.0, 63.435 to 468.0,
            116.565 to 288.0, 116.565 to 216.0, 116.565 to 144.0,
            116.565 to 72.0, 116.565 to 0.0,
            180.0 to 0.0,
        )
        Dodecahedron.faces.zip(faceAngles).forEach { (face, angles) ->
            val tilt = angles.first * PI / 180.0
            val direction = angles.second * PI / 180.0
            val expectedX = Vector3(-sin(direction), cos(direction), 0.0)
            val expectedY = Vector3(-cos(tilt) * cos(direction), -cos(tilt) * sin(direction), sin(tilt))
            assertEquals(1.0, face.textXAxis.dot(expectedX), 1e-5)
            assertEquals(1.0, face.textYAxis.dot(expectedY), 1e-5)
        }
    }

    @Test
    fun faceTwelveHasElevenAboveItWhenItsNumberIsUpright() {
        val front = Dodecahedron.orientToFace(Rotation.identity, 12)
        val upright = Dodecahedron.makeFaceUpright(front, 12)
        val neighbors = (7..11).associateWith { upright.rotate(Dodecahedron.faces[it - 1].normal) }

        assertEquals(0.0, neighbors.getValue(11).x, 1e-8)
        assertTrue(neighbors.getValue(11).y > 0.89)
        assertTrue(neighbors.getValue(10).x > 0.8 && neighbors.getValue(10).y > 0.2)
        assertTrue(neighbors.getValue(9).x > 0.5 && neighbors.getValue(9).y < -0.7)
        assertTrue(neighbors.getValue(8).x < -0.5 && neighbors.getValue(8).y < -0.7)
        assertTrue(neighbors.getValue(7).x < -0.8 && neighbors.getValue(7).y > 0.2)
    }

    @Test
    fun faceOneHasTwoAboveItWhenItsNumberIsUpright() {
        val front = Dodecahedron.orientToFace(Rotation.identity, 1)
        val upright = Dodecahedron.makeFaceUpright(front, 1)
        val neighbor = upright.rotate(Dodecahedron.faces[1].normal)
        assertEquals(0.0, neighbor.x, 1e-8)
        assertTrue(neighbor.y > 0.89)
    }

    @Test
    fun everyFaceChangeUsesShortestTurnThenMakesTheNumberUpright() {
        Dodecahedron.faces.forEach { initialFace ->
            val initialFront = Dodecahedron.orientToFace(Rotation.identity, initialFace.number)
            val start = Dodecahedron.makeFaceUpright(initialFront, initialFace.number)
            Dodecahedron.faces.forEach { targetFace ->
                val initialNormal = start.rotate(targetFace.normal)
                val front = Dodecahedron.orientToFace(start, targetFace.number)
                val halfway = start.interpolateTo(front, 0.5)
                val initialAngle = acos(initialNormal.z.coerceIn(-1.0, 1.0))
                val halfwayAngle = acos(halfway.rotate(targetFace.normal).z.coerceIn(-1.0, 1.0))
                assertEquals(initialAngle / 2.0, halfwayAngle, 1e-7)
                assertEquals(1.0, front.rotate(targetFace.normal).z, 1e-8)

                val upright = Dodecahedron.makeFaceUpright(front, targetFace.number)
                val normal = upright.rotate(targetFace.normal)
                val textXAxis = upright.rotate(targetFace.textXAxis)
                assertEquals(1.0, normal.z, 1e-8)
                assertEquals(1.0, textXAxis.x, 1e-8)
                assertEquals(0.0, textXAxis.y, 1e-8)
                assertEquals(0.0, textXAxis.z, 1e-8)
            }
        }
    }

    @Test
    fun aNewFaceCanInterruptAnInProgressTurn() {
        val firstTarget = Dodecahedron.orientToFace(Rotation.identity, 6)
        val interrupted = Rotation.identity.interpolateTo(firstTarget, 0.35)
        val nextTarget = Dodecahedron.orientToFace(interrupted, 9)
        val upright = Dodecahedron.makeFaceUpright(nextTarget, 9)

        assertEquals(9, Dodecahedron.frontFace(upright))
        assertEquals(1.0, upright.rotate(Dodecahedron.faces[8].textXAxis).x, 1e-8)
    }
}
