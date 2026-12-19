package com.foodbuzz

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Regression tests for customer system-Back navigation: the stack is derived
 * from forward `screen` changes (customerBackStackAfter), and Back pops it.
 */
class CustomerBackStackTest {

    private val home = CustomerScreen.Home

    @Test
    fun detailPushesOverHome() {
        val s1 = customerBackStackAfter(listOf(home), CustomerScreen.Search)
        assertEquals(listOf(home, CustomerScreen.Search), s1)
        val s2 = customerBackStackAfter(s1, CustomerScreen.Restaurant("r1", "Cafe"))
        assertEquals(listOf(home, CustomerScreen.Search, CustomerScreen.Restaurant("r1", "Cafe")), s2)
        // Back pops to the actual previous screen (Search), not a hardcoded parent.
        assertEquals(CustomerScreen.Search, s2.dropLast(1).last())
    }

    @Test
    fun tabRootResetsStack() {
        val stack = listOf(home, CustomerScreen.Restaurant("r1", "Cafe"))
        assertEquals(
            listOf(home, CustomerScreen.Cart),
            customerBackStackAfter(stack, CustomerScreen.Cart),
        )
        assertEquals(
            listOf(home),
            customerBackStackAfter(stack, CustomerScreen.Home),
        )
    }

    @Test
    fun subpagesPushOverTheirTab() {
        var stack = listOf(home, CustomerScreen.Account)
        stack = customerBackStackAfter(stack, CustomerScreen.Addresses)
        assertEquals(listOf(home, CustomerScreen.Account, CustomerScreen.Addresses), stack)
        stack = customerBackStackAfter(stack, CustomerScreen.Orders)
        stack = customerBackStackAfter(stack, CustomerScreen.OrderDetail("o1"))
        assertEquals(CustomerScreen.Orders, stack.dropLast(1).last())
        assertEquals(CustomerScreen.Addresses, stack.dropLast(2).last())
        assertEquals(CustomerScreen.Account, stack.dropLast(3).last())
        assertEquals(home, stack.dropLast(4).last())
    }

    @Test
    fun checkoutPlaceReplacesWithOrdersStack() {
        val stack = listOf(home, CustomerScreen.Cart, CustomerScreen.Checkout)
        val after = customerBackStackAfter(stack, CustomerScreen.OrderDetail("o9"))
        assertEquals(listOf(home, CustomerScreen.Orders, CustomerScreen.OrderDetail("o9")), after)
    }

    @Test
    fun sameScreenIsNoOp() {
        val stack = listOf(home, CustomerScreen.Grocery)
        assertEquals(stack, customerBackStackAfter(stack, CustomerScreen.Grocery))
        assertEquals(listOf(home), customerBackStackAfter(listOf(home), home))
    }

    @Test
    fun rewardsAndProPushOverAccountAndWallet() {
        // Test 24 navigation: Rewards and Pro are detail subpages pushed
        // over Account (and Pro over Wallet), so system Back returns to the
        // actual previous screen.
        var stack = customerBackStackAfter(listOf(home, CustomerScreen.Account), CustomerScreen.Rewards)
        assertEquals(listOf(home, CustomerScreen.Account, CustomerScreen.Rewards), stack)
        stack = customerBackStackAfter(listOf(home, CustomerScreen.Account), CustomerScreen.Pro)
        assertEquals(listOf(home, CustomerScreen.Account, CustomerScreen.Pro), stack)
        stack = customerBackStackAfter(
            listOf(home, CustomerScreen.Account, CustomerScreen.Wallet),
            CustomerScreen.Pro,
        )
        assertEquals(CustomerScreen.Wallet, stack.dropLast(1).last())
        assertEquals(CustomerScreen.Pro, stack.last())
    }

    @Test
    fun groceryTabRootKeepsHomeUnderneath() {
        assertEquals(
            listOf(home, CustomerScreen.Grocery),
            customerBackStackAfter(listOf(home), CustomerScreen.Grocery),
        )
    }
}
