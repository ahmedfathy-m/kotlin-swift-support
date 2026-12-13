package com.fathy.showcase

import com.fathy.showcase.defaults.BookingDraft
import com.fathy.showcase.enums.OrderStatus
import com.fathy.showcase.enums.Priority
import com.fathy.showcase.flows.CounterStream
import com.fathy.showcase.foundation.EventPass
import com.fathy.showcase.immutable.ConcurrencyPayload
import com.fathy.showcase.naming.RawPricingEngine
import com.fathy.showcase.naming.formatCurrencyAmount
import com.fathy.showcase.naming.formatGreeting
import com.fathy.showcase.primitives.MetricsSnapshot
import com.fathy.showcase.results.CheckoutError
import com.fathy.showcase.results.CheckoutRepository
import com.fathy.showcase.results.Either
import com.fathy.showcase.results.PaymentDeclinedException
import com.fathy.showcase.results.parseCurrencyCode
import com.fathy.showcase.sealed.LoadingState
import com.fathy.showcase.sealed.NetworkError
import com.fathy.showcase.sealed.SealedDemoHelper
import com.fathy.showcase.suspendfn.DemoArticleRepository
import com.fathy.showcase.suspendfn.fetchRemoteGreeting
import com.fathy.showcase.valueclasses.EventID
import com.fathy.showcase.valueclasses.MoneyEGP
import com.fathy.showcase.valueclasses.SeatCode
import com.fathy.showcase.valueclasses.TicketReservation
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

class ShowcaseTest {

    @Test
    fun `sealed, enum, primitives, defaults, foundation, naming, value classes, and flows behave consistently`() = runTest {
        val sealedHelper = SealedDemoHelper()
        assertEquals("Loaded: Ready", sealedHelper.describe(sealedHelper.makeLoaded("Ready")))
        assertEquals("HTTP 503: Maintenance", sealedHelper.errorMessage(NetworkError.ServerError(503L, "Maintenance")))

        assertEquals(Priority.HIGH, Priority.MEDIUM.escalate())
        assertTrue(OrderStatus.COMPLETED.isTerminal)
        assertFalse(OrderStatus.IN_PROGRESS.isTerminal)

        val metrics = MetricsSnapshot()
        assertEquals(96L, metrics.totalSamples(bonus = 10L))

        val draft = BookingDraft()
        assertEquals(200L, draft.totalUSD())
        assertEquals(160L, draft.totalUSD(discountPercent = 20L))

        val pass = EventPass()
        assertEquals(pass.qrText.length.toLong(), pass.measurePayload(pass.qrData()))
        assertEquals(pass.startsAt + 30.minutes, pass.postponed(30.minutes).startsAt)

        assertEquals("Welcome, Swift!", formatGreeting("Swift", enthusiastic = true))
        assertEquals("EGP 450", formatCurrencyAmount(450L))
        val calc = RawPricingEngine(discountActive = true)
        assertEquals(102L, calc.calculateQuote(subtotal = 100L))

        val reservation = TicketReservation(discount = MoneyEGP(100L))
        assertEquals(MoneyEGP(350L), reservation.netTotal)
        assertTrue(SeatCode("A-1").isFrontRow())

        val payload = ConcurrencyPayload(reservation = reservation, activeSeat = LoadingState.Loaded(SeatCode("A-1")))
        assertEquals(LoadingState.Loaded(SeatCode("A-1")), payload.activeSeat)

        val stream = CounterStream()
        stream.increment(3L)
        assertEquals(3L, stream.state.value.count)
        assertEquals(listOf(3L, 2L, 1L, 0L), stream.countdown(3L).toList())
    }

    @Test
    fun `suspend repository supports cooperative cancellation, refined models, and errors`() = runTest {
        val repo = DemoArticleRepository()
        assertEquals(2, repo.fetchCatalog(limit = 2).size)
        assertNotNull(repo.findArticle(EventID(1L)))
        assertEquals(1, repo.loadArticlesForPriority(Priority.CRITICAL).size)
        assertTrue(repo.initSession())
        assertEquals("Hello from cancellable Kotlin coroutine, KMP!", fetchRemoteGreeting("KMP"))

        val job = async { repo.runCancellableJob(durationMillis = 5_000L) }
        delay(200L)
        job.cancelAndJoin()
        assertEquals(1L, repo.cancellationCount)
        assertEquals(0L, repo.completedCount)

        assertFailsWith<IllegalStateException> {
            repo.simulateFailure(shouldFail = true)
        }
        assertEquals("Recovered cleanly", repo.simulateFailure(shouldFail = false))
    }

    @Test
    fun `checkout repository models Result, Either, and Throws failures`() = runTest {
        val repo = CheckoutRepository()
        assertEquals(3, repo.parseQuantity(" 3 ").getOrThrow())
        assertTrue(repo.parseQuantity("three").isFailure)
        assertTrue(repo.lastReceipt.isFailure)

        assertEquals(Either.Right(25L), repo.applyCoupon("swift25"))
        assertEquals(Either.Left(CheckoutError.InvalidCoupon("NOPE")), repo.applyCoupon("NOPE"))

        assertEquals(1_999L, repo.authorize(amountCents = 1_999L).amountCents)
        assertFailsWith<PaymentDeclinedException> { repo.authorize(amountCents = 99_999L) }
        assertFailsWith<IllegalArgumentException> { repo.refund(receiptId = 0L) }
        assertFailsWith<PaymentDeclinedException> { repo.refund(receiptId = 2L) }

        assertEquals(Either.Left(CheckoutError.EmptyCart), repo.submitOrder(quantity = 0))
        assertEquals(Either.Left(CheckoutError.OutOfStock(5L)), repo.submitOrder(quantity = 9))
        val placed = repo.submitOrder(quantity = 2)
        assertTrue(placed is Either.Right)
        assertEquals(placed.value, repo.lastReceipt.getOrThrow())

        assertEquals(48.5, repo.fetchExchangeRate("egp").getOrThrow())
        assertTrue(repo.fetchExchangeRate("XYZ").isFailure)
        assertEquals("USD", parseCurrencyCode(" usd ").getOrThrow())
        assertTrue(parseCurrencyCode("US").isFailure)
    }
}
