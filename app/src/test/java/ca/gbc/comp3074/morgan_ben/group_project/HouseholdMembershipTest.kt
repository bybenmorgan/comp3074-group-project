package ca.gbc.comp3074.morgan_ben.group_project

import org.junit.Assert.*
import org.junit.Test

class HouseholdMembershipTest {
    private fun household(id: String, vararg members: String) =
        Household(id, "Home", false, "", members.toList())

    @Test fun inviteCodesRequireAnExactCaseSensitiveDocumentId() {
        assertTrue(validInviteCode("aB0123456789CDefGHiJ"))
        listOf("", " ", "ABC123", "a".repeat(19), "a".repeat(21),
            "a".repeat(19) + "/", "a".repeat(19) + "é", " " + "a".repeat(20))
            .forEach { assertFalse(it, validInviteCode(it)) }
    }

    @Test fun householdNameHasUsefulBounds() {
        assertFalse(validHouseholdName("  "))
        assertTrue(validHouseholdName("Our home"))
        assertTrue(validHouseholdName("a".repeat(80)))
        assertFalse(validHouseholdName("a".repeat(81)))
    }

    @Test fun noMembershipRoutesToSetupEvenWithAnOldSelection() {
        val result = resolveMembership("alice", emptyList(), "old-home")
        assertTrue(result.households.isEmpty())
        assertNull(result.active)
        assertNull(result.activeId)
    }

    @Test fun householdRenamesAreTrimmedBeforeValidatingTheirLength() {
        listOf("", " ", "\n\t", "\u00a0", "a".repeat(81), " " + "a".repeat(81) + " ")
            .forEach { assertNull(it, normalizedHouseholdName(it)) }
        assertEquals("A", normalizedHouseholdName(" A "))
        assertEquals("a".repeat(80), normalizedHouseholdName(" \t" + "a".repeat(80) + "\n"))
        assertEquals("Our home", normalizedHouseholdName("  Our home  "))
        assertEquals("Élodie 王", normalizedHouseholdName(" Élodie 王 "))
    }

    @Test fun anotherAccountsMembershipCannotBecomeActive() {
        val result = resolveMembership("alice", listOf(household("bob-home", "bob")), "bob-home")
        assertTrue(result.households.isEmpty())
        assertNull(result.active)
    }

    @Test fun multipleMembershipsKeepTheUsersSelection() {
        val a = household("a", "alice", "bob")
        val b = household("b", "alice")
        val result = resolveMembership("alice", listOf(b, a), "b")
        assertEquals(listOf(a, b), result.households)
        assertEquals(b, result.active)
        assertEquals(listOf("alice", "bob"), result.households.first().memberUids)
    }

    @Test fun leavingActiveHouseholdSelectsADeterministicRemainingMembership() {
        val result = resolveMembership("alice", listOf(
            household("z", "alice"), household("left", "bob"), household("a", "alice")
        ), "left")
        assertEquals("a", result.activeId)
        assertEquals(listOf("a", "z"), result.households.map { it.id })
    }

    @Test fun leavingLastMembershipDoesNotKeepAPrototypeHousehold() {
        val result = resolveMembership("alice", listOf(household("left", "bob")), "left")
        assertNull(result.active)
        assertTrue(result.households.isEmpty())
    }

    @Test fun memberLabelsFollowCurrentUidsAndIgnoreLeftoverRecords() {
        val home = household("home", "alice", "bob").copy(memberLabels = mapOf(
            "alice" to "alice@example.com", "bob" to "bob@example.com", "left" to "left@example.com"
        ))
        assertEquals(listOf(
            HouseholdMember("alice", "alice@example.com"), HouseholdMember("bob", "bob@example.com")
        ), home.members)
        assertEquals(listOf(HouseholdMember("bob", "bob@example.com")),
            home.copy(memberUids = listOf("bob")).members)
    }

    @Test fun missingOrBlankLabelsFallBackToIdentity() {
        val home = household("home", "alice", "bob", "eve").copy(
            memberLabels = mapOf("bob" to "", "eve" to "  ")
        )
        assertEquals(listOf(
            HouseholdMember("alice", "alice"), HouseholdMember("bob", "bob"), HouseholdMember("eve", "eve")
        ), home.members)
    }

    @Test fun displayNamesAreTrimmedBeforeValidatingTheirLength() {
        listOf("", " ", "\n\t", "a".repeat(81), " " + "a".repeat(81) + " ")
            .forEach { assertNull(it, normalizedDisplayName(it)) }
        assertEquals("A", normalizedDisplayName(" A "))
        assertEquals("a".repeat(80), normalizedDisplayName(" \t" + "a".repeat(80) + "\n"))
        assertEquals("Ben Morgan", normalizedDisplayName("  Ben Morgan  "))
        assertEquals("Élodie 王", normalizedDisplayName(" Élodie 王 "))
    }

    @Test fun legacyAccountsAndMembersDoNotNeedProfiles() {
        val home = household("home", "alice").copy(memberLabels = mapOf("alice" to "alice@example.com"))
        val membership = resolveMembership("alice", listOf(home), "home")
        assertNull(membership.displayName)
        assertNull(membership.active!!.creatorUid)
        assertNull(membership.active!!.creator)
        val member = membership.active!!.members.single()
        assertNull(member.displayName)
        assertEquals("alice@example.com", member.email)
        assertEquals("alice@example.com", member.name)
    }

    @Test fun displayNamesDoNotReplaceIdentityOrExpenseLabels() {
        val home = household("home", "alice").copy(
            memberLabels = mapOf("alice" to "alice@example.com"),
            memberDisplayNames = mapOf("alice" to "Alice")
        )
        val member = home.members.single()
        assertEquals("alice", member.uid)
        assertEquals("Alice", member.displayName)
        assertEquals("Alice", member.name)
        assertEquals("alice@example.com", member.label)
        assertEquals(member.label, member.email)
        val expense = SharedExpense("expense", "Dinner", 100, member.uid, member.label,
            listOf(member.uid), member.uid, 1)
        val renamed = home.copy(memberDisplayNames = mapOf("alice" to "New name")).members.single()
        assertEquals("New name", renamed.name)
        assertEquals(expense.payerUid, renamed.uid)
        assertEquals(expense.payerLabel, renamed.label)
        assertEquals("alice@example.com", expense.payerLabel)
    }

    @Test fun blankDisplayNamesUseEmailAndDepartedMembersStayOutOfTheList() {
        val home = household("home", "alice").copy(
            memberLabels = mapOf("alice" to "alice@example.com", "bob" to "bob@example.com"),
            memberDisplayNames = mapOf("alice" to "  ", "bob" to "Bob")
        )
        assertEquals(listOf("alice"), home.members.map { it.uid })
        assertEquals("alice@example.com", home.members.single().name)
    }

    @Test fun creatorIdentificationUsesRecordedUidEvenAfterTheyLeave() {
        val home = household("home", "bob").copy(
            creatorUid = "alice",
            memberLabels = mapOf("alice" to "alice@example.com"),
            memberDisplayNames = mapOf("alice" to "Alice")
        )
        assertEquals("alice", home.creatorUid)
        assertEquals("Alice", home.creator!!.name)
        assertEquals(listOf("bob"), home.members.map { it.uid })
        assertEquals("alice@example.com", home.copy(memberDisplayNames = emptyMap()).creator!!.name)
        assertEquals("alice", home.copy(memberLabels = emptyMap(), memberDisplayNames = emptyMap()).creator!!.name)
        assertNull(home.copy(creatorUid = null).creator)
    }

    @Test fun loadedProfileDoesNotChangeHouseholdSelection() {
        val home = household("home", "alice")
        val membership = resolveMembership("alice", listOf(home), "home", "Alice")
        assertEquals("Alice", membership.displayName)
        assertEquals(home, membership.active)
        assertEquals("Alice", resolveMembership("alice", emptyList(), null, "Alice").displayName)
    }
}
