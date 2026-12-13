package com.example

import com.example.data.model.Subscriber
import com.example.data.model.SubscriberStatus
import com.example.viewmodel.SubscriberFilter
import com.example.viewmodel.SubscriberListFilter
import com.example.viewmodel.SubscriberSort
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Phase 7C.2-E.3-C.1 regression: the Subscribers tab and the More-hub
 * "all subscribers" jump must render the same company-scoped list. The
 * screen resets its local search/package/manager state on company change
 * and on every external jump (subscriberListResetKey), so the ALL/empty
 * selection always yields exactly the scoped input — never a stale
 * filtered-empty list (e.g. a package id from another company).
 */
@RunWith(RobolectricTestRunner::class)
class SubscriberListConsistencyTest {

    // Mirrors the Guest seeded comp_dijla scope: one ACTIVE wireless subscriber.
    private val scoped = listOf(
        Subscriber(
            id = "sub_hasan", companyId = "comp_dijla", fullName = "Bravo User",
            username = "bravo_w", phone = "07000000001", packageId = "pkg_w30",
            packageName = "Wireless 30M", status = SubscriberStatus.ACTIVE.name,
            online = true, expiryDateMillis = 100L
        )
    )

    private fun allEmpty() = SubscriberListFilter.apply(
        subscribers = scoped,
        filter = SubscriberFilter.ALL,
        query = "",
        packageId = null,
        managerId = null,
        sortBy = SubscriberSort.EXPIRY_DATE,
        sortAsc = true
    )

    @Test
    fun allWithEmptySelectionEqualsScopedList() {
        // Tab header count (filtered.size) == hub subtitle (state.subscribers.size).
        assertEquals(scoped.size, allEmpty().size)
        assertEquals(listOf("sub_hasan"), allEmpty().map { it.id })
    }

    @Test
    fun staleForeignPackageSelectionIsTheOnlyWayToEmpty() {
        // Documents the pre-fix failure class: a retained package id from
        // another company filters the scoped list to zero. The screen now
        // keys selectedPkgId by company + jump reset key, so this state is
        // unreachable via tab/hub navigation.
        val stale = SubscriberListFilter.apply(
            subscribers = scoped,
            filter = SubscriberFilter.ALL,
            query = "",
            packageId = "pkg_from_other_company",
            managerId = null,
            sortBy = SubscriberSort.EXPIRY_DATE,
            sortAsc = true
        )
        assertTrue(stale.isEmpty())
    }

    @Test
    fun statusFilterAndSearchStillApply() {
        val active = SubscriberListFilter.apply(
            scoped, SubscriberFilter.ACTIVE, "", null, null, SubscriberSort.EXPIRY_DATE, true
        )
        assertEquals(1, active.size)
        val expired = SubscriberListFilter.apply(
            scoped, SubscriberFilter.EXPIRED, "", null, null, SubscriberSort.EXPIRY_DATE, true
        )
        assertTrue(expired.isEmpty())
        val byUsername = SubscriberListFilter.apply(
            scoped, SubscriberFilter.ALL, "bravo_w", null, null, SubscriberSort.EXPIRY_DATE, true
        )
        assertEquals(1, byUsername.size)
        val noMatch = SubscriberListFilter.apply(
            scoped, SubscriberFilter.ALL, "no-such-user", null, null, SubscriberSort.EXPIRY_DATE, true
        )
        assertTrue(noMatch.isEmpty())
    }

    @Test
    fun sortingStillApplies() {
        val two = scoped + Subscriber(
            id = "sub_second", companyId = "comp_dijla", fullName = "Alpha User",
            username = "alpha_w", packageId = "pkg_w30", packageName = "Wireless 30M",
            status = SubscriberStatus.ACTIVE.name, expiryDateMillis = 200L
        )
        val byName = SubscriberListFilter.apply(
            two, SubscriberFilter.ALL, "", null, null, SubscriberSort.NAME, true
        )
        assertEquals(listOf("sub_second", "sub_hasan"), byName.map { it.id })
        val byNameDesc = SubscriberListFilter.apply(
            two, SubscriberFilter.ALL, "", null, null, SubscriberSort.NAME, false
        )
        assertEquals(listOf("sub_hasan", "sub_second"), byNameDesc.map { it.id })
    }
}
