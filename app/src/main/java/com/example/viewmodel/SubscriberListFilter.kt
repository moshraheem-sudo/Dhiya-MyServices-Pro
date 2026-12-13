package com.example.viewmodel

import com.example.data.model.Subscriber
import com.example.data.model.SubscriberStatus

/**
 * Phase 7C.2-E.3-C.1: single pure filtering implementation for the
 * subscribers list. Both entry points (bottom-tab and More-hub jump) render
 * the same company-scoped `MainErpUiState.subscribers` through this
 * function, so their counts cannot diverge: with [SubscriberFilter.ALL],
 * an empty query and no package/manager selection, the result is exactly
 * the company-scoped input list.
 */
object SubscriberListFilter {

    fun apply(
        subscribers: List<Subscriber>,
        filter: SubscriberFilter,
        query: String,
        packageId: String?,
        managerId: String?,
        sortBy: SubscriberSort,
        sortAsc: Boolean
    ): List<Subscriber> {
        val base = subscribers.filter { sub ->
            val matchesFilter = when (filter) {
                SubscriberFilter.ALL -> true
                SubscriberFilter.ACTIVE -> sub.status == SubscriberStatus.ACTIVE.name
                SubscriberFilter.EXPIRING -> sub.status == SubscriberStatus.EXPIRING.name
                SubscriberFilter.EXPIRED -> sub.status == SubscriberStatus.EXPIRED.name
                SubscriberFilter.ONLINE -> sub.online
                SubscriberFilter.OFFLINE -> !sub.online
                SubscriberFilter.WITHOUT_INTERNET -> sub.withoutInternet
                SubscriberFilter.WITH_DEBT -> sub.debtAmount > 0.0
                SubscriberFilter.WITH_CREDIT -> sub.creditBalance > 0.0
                SubscriberFilter.NEGLECTED -> sub.neglected
                SubscriberFilter.DISABLED -> sub.status == SubscriberStatus.DISABLED.name
                SubscriberFilter.SUSPENDED -> sub.status == SubscriberStatus.SUSPENDED.name
                SubscriberFilter.INACTIVE -> sub.status == SubscriberStatus.INACTIVE.name
                SubscriberFilter.TELEGRAM_LINKED -> sub.telegramLinked
                SubscriberFilter.FREE_TRIAL -> sub.isFreeTrial
            }
            val matchesPkg = packageId == null || sub.packageId == packageId
            val matchesMgr = managerId == null || sub.managerId == managerId
            val q = query.trim().lowercase()
            val matchesSearch = q.isEmpty() ||
                sub.fullName.lowercase().contains(q) ||
                sub.username.lowercase().contains(q) ||
                sub.phone.lowercase().contains(q) ||
                sub.area.orEmpty().lowercase().contains(q)
            matchesFilter && matchesPkg && matchesMgr && matchesSearch
        }
        val sorted = when (sortBy) {
            SubscriberSort.EXPIRY_DATE -> base.sortedBy { it.expiryDateMillis }
            SubscriberSort.REMAINING_DAYS -> base.sortedBy { it.remainingDays }
            SubscriberSort.DEBT -> base.sortedBy { it.debtAmount }
            SubscriberSort.NAME -> base.sortedBy { it.fullName }
            SubscriberSort.USERNAME -> base.sortedBy { it.username }
            SubscriberSort.PACKAGE -> base.sortedBy { it.packageName }
            SubscriberSort.PHONE -> base.sortedBy { it.phone }
            SubscriberSort.USAGE -> base.sortedBy { it.downloadGb + it.uploadGb }
            SubscriberSort.PRICE -> base.sortedBy { it.packagePrice }
        }
        return if (sortAsc) sorted else sorted.reversed()
    }
}
