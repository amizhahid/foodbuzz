package com.foodbuzz.ui

import org.junit.Assert.*
import org.junit.Test

class AdminOperationsTest {
    @Test fun supportSearchPreservesPhoneAndFilters() {
        val q = AdminQuery(" +880 12&3 ", "submitted", "urgent", true, 2)
        assertEquals("/v1/support/admin/tickets?page=2&q=%2B880+12%263&status=submitted&priority=urgent&refunds=1",
            q.path(AdminTab.Support))
        assertEquals("/v1/support/admin/tickets/ticket-a?page=3",
            q.copy(selected="ticket-a",detailPage=3).path(AdminTab.Support))
    }

    @Test fun customerAndRiderQueriesAreScoped() {
        val q = AdminQuery(filter="suspended")
        assertTrue(q.path(AdminTab.Customers).endsWith("kind=customer&filter=suspended"))
        assertTrue(q.path(AdminTab.Riders).endsWith("kind=rider&filter=suspended"))
        assertEquals("/v1/admin/operations/accounts/u1?page=0",q.copy(selected="u1").path(AdminTab.Riders))
    }

    @Test fun escalationTimingBoundariesMatchBackend() {
        assertTrue(validWindows(30,60,60,60))
        assertTrue(validWindows(1799,1800,3600,7200))
        assertFalse(validWindows(30,30,60,60))
        assertFalse(validWindows(120,180,179,300))
        assertFalse(validWindows(120,180,300,299))
        assertFalse(validWindows(120,180,300,7201))
    }
}
