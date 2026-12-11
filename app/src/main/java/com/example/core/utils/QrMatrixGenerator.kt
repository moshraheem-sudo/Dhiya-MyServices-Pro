package com.example.core.utils

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.security.MessageDigest

/**
 * Generates a deterministic 25x25 2D QR-style visual matrix with standard 7x7 finder patterns
 * and encoded payload bits for Subscriber Portal QR Login preview & sharing.
 */
object QrMatrixGenerator {
    fun generateMatrix(payload: String, size: Int = 25): Array<BooleanArray> {
        val grid = Array(size) { BooleanArray(size) }
        drawFinderPattern(grid, 0, 0)
        drawFinderPattern(grid, 0, size - 7)
        drawFinderPattern(grid, size - 7, 0)

        // Timing patterns
        for (i in 8 until size - 8) {
            val bit = i % 2 == 0
            grid[6][i] = bit
            grid[i][6] = bit
        }

        // Alignment pattern near bottom-right
        val alignPos = size - 9
        for (r in -2..2) {
            for (c in -2..2) {
                val border = kotlin.math.abs(r) == 2 || kotlin.math.abs(c) == 2
                val center = r == 0 && c == 0
                grid[alignPos + r][alignPos + c] = border || center
            }
        }

        // Deterministic payload hash bits filling remaining data modules
        val bytes = MessageDigest.getInstance("SHA-256").digest(payload.toByteArray()) +
            payload.toByteArray()
        var bitIndex = 0
        for (r in 0 until size) {
            for (c in 0 until size) {
                val inFinder = (r < 8 && c < 8) || (r < 8 && c >= size - 8) || (r >= size - 8 && c < 8)
                val inTiming = r == 6 || c == 6
                val inAlign = r in (alignPos - 2)..(alignPos + 2) && c in (alignPos - 2)..(alignPos + 2)
                if (!inFinder && !inTiming && !inAlign) {
                    val b = bytes[(bitIndex / 8) % bytes.size].toInt()
                    val bit = ((b shr (bitIndex % 8)) and 1) == 1
                    grid[r][c] = bit
                    bitIndex++
                }
            }
        }
        return grid
    }

    private fun drawFinderPattern(grid: Array<BooleanArray>, row: Int, col: Int) {
        for (r in 0 until 7) {
            for (c in 0 until 7) {
                val outer = r == 0 || r == 6 || c == 0 || c == 6
                val inner = r in 2..4 && c in 2..4
                grid[row + r][col + c] = outer || inner
            }
        }
    }
}

@Composable
fun QrCodeCanvas(
    payload: String,
    size: Dp = 180.dp,
    modifier: Modifier = Modifier
) {
    val matrix = remember(payload) { QrMatrixGenerator.generateMatrix(payload) }
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White)
            .padding(12.dp)
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val count = matrix.size
            val cellSize = this.size.width / count
            for (r in 0 until count) {
                for (c in 0 until count) {
                    if (matrix[r][c]) {
                        drawRect(
                            color = Color(0xFF0B132B),
                            topLeft = Offset(c * cellSize, r * cellSize),
                            size = Size(cellSize + 0.5f, cellSize + 0.5f)
                        )
                    }
                }
            }
        }
    }
}
