package com.fathy.showcase.primitives

import com.fathy.showcase.annotations.Immutable

/**
 * Demonstrates 64-bit integer mapping (`Long` → `Int`, `Int` → `Int32`), nullable primitive
 * unboxing (`Int?`, `Long?`, `Double?`, `Boolean?`), and primitive collection unboxing
 * (`List<Long>`, `Map<Long, Double>`) with zero `KotlinInt`/`KotlinLong`/`KotlinDouble` wrappers in Swift.
 *
 * @property totalRequests Total requests (`Long` → Swift `Int` on 64-bit).
 * @property retryLimit Fixed 32-bit retry cap (`Int` → Swift `Int32`).
 * @property errorRate Optional error ratio (`Double?` → Swift `Double?`).
 * @property latencyMillis Optional p95 latency in milliseconds (`Long?` → Swift `Int?`).
 * @property healthy Optional health check verdict (`Boolean?` → Swift `Bool?`).
 * @property recentCounts Unboxed `[Int]` sample series.
 * @property bucketRates Unboxed `[Int: Double]` percentile map.
 */
@Immutable
data class MetricsSnapshot(
    val totalRequests: Long = 1_240L,
    val retryLimit: Int = 3,
    val errorRate: Double? = 0.015,
    val latencyMillis: Long? = 42L,
    val healthy: Boolean? = true,
    val recentCounts: List<Long> = listOf(12L, 18L, 25L, 31L),
    val bucketRates: Map<Long, Double> = mapOf(50L to 0.5, 95L to 0.95, 99L to 0.99),
) {
    /** Computes the sum of [recentCounts] plus an optional [bonus]. */
    fun totalSamples(bonus: Long? = null): Long = recentCounts.sum() + (bonus ?: 0L)
}
