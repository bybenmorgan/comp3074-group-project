package ca.gbc.comp3074.morgan_ben.group_project

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class HouseholdBoardTest {
    @Test
    fun choresKeepMemberWrittenFieldsAndIgnoreBlankTitles() {
        val chore = parseChore("chore-1", mapOf("title" to "Sweep", "assigneeUid" to "bob", "done" to true), 5)
        assertEquals(ChoreItem("chore-1", "Sweep", "bob", "", true, 5, assigneeUid = "bob"), chore)
        assertNull(parseChore("blank", mapOf("title" to "  ")))
        assertNull(parseChore("", mapOf("title" to "Sweep")))
    }

    @Test
    fun legacyChoresKeepDisplayTextAndOneTimeCompletion() {
        val chore = parseChore("legacy", mapOf("title" to "Sweep", "assignee" to "Assigned to Bob",
            "due" to "Today", "done" to true))!!
        assertNull(chore.assigneeUid)
        assertNull(chore.dueDateMillis)
        assertEquals("Assigned to Bob", chore.assigneeName(emptyList()))
        assertEquals("Today", chore.dueText())
        assertEquals("none", chore.repeat)
        assertFalse(choreCompletion(chore, false, 0).done)
        assertTrue(choreCompletion(chore.copy(done = false), true, 0).done)
    }

    @Test
    fun assigneeUsesUidRatherThanDuplicateNamesAndKeepsDepartedMemberFallback() {
        val chore = parseChore("new", mapOf("title" to "Sweep", "assigneeUid" to "bob",
            "assigneeLabel" to "Bob at creation", "dueDate" to choreDate(2026, 11, 5)))!!
        val members = listOf(HouseholdMember("alice", "alice@example.com", "Bob"),
            HouseholdMember("bob", "bob@example.com", "Robert"))
        assertEquals("bob", chore.assigneeUid)
        assertEquals("Robert", chore.assigneeName(members))
        assertEquals("bob@example.com", chore.assigneeName(listOf(HouseholdMember("bob", "bob@example.com"))))
        assertEquals("Bob at creation", chore.assigneeName(members.take(1)))
        assertEquals("none", chore.repeat)
    }

    @Test
    fun dueDatesOrderAcrossMonthsBeforeUndatedLegacyChores() {
        val later = ChoreItem("later", "Sweep", "Bob", "", false, dueDateMillis = choreDate(2027, 0, 1))
        val earlier = later.copy(id = "earlier", dueDateMillis = choreDate(2026, 11, 31))
        val legacy = later.copy(id = "legacy", dueDateMillis = null, due = "Today")
        assertEquals(listOf("earlier", "later", "legacy"), sortedChores(listOf(legacy, later, earlier)).map { it.id })
    }

    @Test
    fun recurringChoreParsingKeepsTheOccurrenceAndRejectsInvalidSchedules() {
        val fields = mapOf("title" to "Sweep", "assigneeUid" to "bob", "assigneeLabel" to "Bob",
            "dueDate" to choreDate(2026, 11, 5), "repeat" to "weekly", "occurrence" to 3L)
        val chore = parseChore("weekly", fields)!!
        assertEquals("weekly", chore.repeat)
        assertEquals(3L, chore.occurrence)
        assertEquals(choreDate(2026, 11, 5), chore.dueDateMillis)
        assertNull(parseChore("invalid", fields + ("repeat" to "monthly")))
        assertNull(parseChore("invalid", fields + ("dueDate" to 1L)))
        assertNull(parseChore("invalid", fields - "dueDate"))
    }

    @Test
    fun dailyAndWeeklyAdvanceFromScheduledDateAcrossLeapDaysAndYears() {
        val daily = ChoreItem("daily", "Sweep", "Bob", "", false,
            dueDateMillis = choreDate(2028, 1, 28), repeat = "daily")
        val leapDay = choreCompletion(daily, true, 0)
        assertEquals(choreDate(2028, 1, 29), leapDay.dueDateMillis)
        assertEquals(choreDate(2028, 2, 1), choreCompletion(leapDay, true, 1).dueDateMillis)
        val weekly = daily.copy(dueDateMillis = choreDate(2026, 11, 29), repeat = "weekly")
        assertEquals(choreDate(2027, 0, 5), choreCompletion(weekly, true, 0).dueDateMillis)
        assertFalse(leapDay.done)
        assertEquals(1L, leapDay.occurrence)
        assertEquals(daily, choreCompletion(daily, false, 0))
    }

    @Test
    fun retryAndStaleCompletionsCannotAdvanceTheSameOccurrenceTwice() {
        for (repeat in listOf("daily", "weekly")) {
            val original = ChoreItem("repeat", "Sweep", "Bob", "", false,
                dueDateMillis = choreDate(2026, 11, 5), repeat = repeat)
            val advanced = choreCompletion(original, true, 0)
            assertEquals(advanced, choreCompletion(advanced, true, 0))
            val second = choreCompletion(advanced, true, 1)
            assertEquals(2L, second.occurrence)
            assertEquals(second, choreCompletion(second, true, 0))
        }
    }

    @Test
    fun calendarDatesValidateAndIgnoreDaylightSavingAndDisplayTimezone() {
        assertNull(choreDate(2026, 1, 29))
        assertNull(choreDate(2026, 12, 1))
        assertFalse(validChoreDate(null))
        assertFalse(validChoreDate(1L))
        assertFalse(validChoreRepeat("monthly"))
        val previousZone = TimeZone.getDefault()
        val expectedText = choreDateText(choreDate(2026, Calendar.MARCH, 8)!!)
        try {
            for (zone in listOf("America/Halifax", "Pacific/Honolulu", "Pacific/Auckland")) {
                TimeZone.setDefault(TimeZone.getTimeZone(zone))
                val before = choreDate(2026, Calendar.MARCH, 8)!!
                val chore = ChoreItem("dst", "Sweep", "Bob", "", false, dueDateMillis = before, repeat = "daily")
                assertEquals(choreDate(2026, Calendar.MARCH, 9), choreCompletion(chore, true, 0).dueDateMillis)
                assertEquals(expectedText, chore.dueText())
            }
        } finally {
            TimeZone.setDefault(previousZone)
        }
    }

    @Test
    fun groceriesAndAppointmentsRejectOversizedText() {
        assertEquals(GroceryItem("g", "Milk", false, 2), parseGrocery("g", mapOf("name" to "Milk"), 2))
        assertNull(parseGrocery("g", mapOf("name" to "m".repeat(121))))
        assertNull(parseAppointment("a", mapOf("title" to "Vet", "date" to "d".repeat(41), "time" to "9:00")))
        assertEquals(
            AppointmentItem("a", "Vet", "Oct. 12", "9:00", 3),
            parseAppointment("a", mapOf("title" to "Vet", "date" to "Oct. 12", "time" to "9:00"), 3)
        )
    }

    @Test
    fun listsSortByCreationThenId() {
        val chores = sortedChores(listOf(
            ChoreItem("b", "Later", "Ada", "Today", false, 20),
            ChoreItem("a", "Earlier", "Ben", "Today", true, 10),
            ChoreItem("c", "Same", "Ada", "Today", false, 10)
        ))
        assertEquals(listOf("a", "c", "b"), chores.map { it.id })
    }

    @Test
    fun petFlagsFollowTheHouseholdTaskKeys() {
        val today = "2026-12-05"
        val pet = parsePetCare(mapOf(
            "day" to today,
            HouseholdRepository.PET_MORNING_WALK to true,
            "${HouseholdRepository.PET_MORNING_WALK}By" to "Alex",
            "${HouseholdRepository.PET_MORNING_WALK}At" to 1_700_000_000_000L,
            HouseholdRepository.PET_DINNER to true,
            "extra" to true
        ), today)
        assertTrue(pet.checked(HouseholdRepository.PET_MORNING_WALK))
        assertEquals("Alex", pet.task(HouseholdRepository.PET_MORNING_WALK).by)
        assertEquals(1_700_000_000_000L, pet.task(HouseholdRepository.PET_MORNING_WALK).atMillis)
        assertFalse(pet.checked(HouseholdRepository.PET_NIGHT_WALK))
        assertTrue(pet.with(HouseholdRepository.PET_BREAKFAST, true).checked(HouseholdRepository.PET_BREAKFAST))
        assertEquals(PetCareState(day = today), parsePetCare(null, today))
        assertFalse(parsePetCare(mapOf(
            "day" to "2026-12-04",
            HouseholdRepository.PET_MORNING_WALK to true,
            "${HouseholdRepository.PET_MORNING_WALK}By" to "Alex"
        ), today).checked(HouseholdRepository.PET_MORNING_WALK))
        assertTrue(validPetTask(HouseholdRepository.PET_NIGHT_WALK))
        assertFalse(validPetTask("bath"))
    }

    @Test
    fun medicationCountsWithAllDailyTasksAndCanBeCorrected() {
        val today = "2026-12-06"
        val pet = parsePetCare(mapOf("day" to today, "medication" to true,
            "medicationBy" to "Ben", "medicationAt" to 123L), today)
        assertTrue(validPetTask(HouseholdRepository.PET_MEDICATION))
        assertEquals(PetTaskRecord(true, "Ben", 123L), pet.medication)
        assertEquals(1, petTaskKeys.count { pet.checked(it) })
        val complete = petTaskKeys.fold(pet) { state, key -> state.with(key, true, "Ben", 123L) }
        assertEquals(5, petTaskKeys.count { complete.checked(it) })
        assertEquals(PetTaskRecord(), complete.with("medication", false).medication)
        assertEquals(4, petTaskKeys.count { complete.with("medication", false).checked(it) })
    }

    @Test
    fun newDayResetsEveryTaskWithoutChangingSavedHistoryAndLegacyRecordsStillLoad() {
        val fields = mutableMapOf<String, Any>("day" to "2026-12-06")
        petTaskKeys.forEach { key ->
            fields[key] = true
            fields["${key}By"] = "Ben"
            fields["${key}At"] = 123L
        }
        val history = listOf(PetActivityRecord("saved", "medication", true, "ben", "Ben", "2026-12-06", 123L))
        val board = HouseholdBoard(pet = parsePetCare(fields, "2026-12-07"), petHistory = history)
        assertEquals(PetCareState(day = "2026-12-07"), board.pet)
        assertTrue(petTaskKeys.none { board.pet.checked(it) })
        assertEquals(history, board.petHistory)
        val legacy = parsePetCare(mapOf("day" to "2026-12-06", "breakfast" to true), "2026-12-06")
        assertTrue(legacy.breakfast.done)
        assertFalse(legacy.medication.done)
        assertEquals(emptyList<PetActivityRecord>(), HouseholdBoard(pet = legacy).petHistory)
    }

    @Test
    fun historyParsesIdentityCorrectionsAndRejectsMalformedEntries() {
        val fields = mapOf("key" to "medication", "checked" to false, "uid" to "ben",
            "by" to "ben@example.com", "day" to "2026-12-06", "at" to 123L, "previousId" to "done")
        assertEquals(PetActivityRecord("correction", "medication", false, "ben", "ben@example.com",
            "2026-12-06", 123L, "done"), parsePetActivity("correction", fields))
        assertNull(parsePetActivity("", fields))
        for (key in fields.keys) assertNull(parsePetActivity("invalid", fields - key))
        for ((key, value) in listOf("key" to "bath", "checked" to "true", "uid" to " ",
            "by" to " ", "by" to "b".repeat(321), "day" to "yesterday", "at" to 0L,
            "at" to "123", "previousId" to "invalid")) {
            assertNull(parsePetActivity("invalid", fields + (key to value)))
        }
    }

    @Test
    fun historyOrdersNewestFirstWithStableTiesAndKeepsOlderDays() {
        val first = PetActivityRecord("a", "breakfast", true, "ben", "Ben", "2026-12-05", 1L)
        val later = first.copy(id = "b", day = "2026-12-06", atMillis = 2L)
        assertEquals(listOf("b", "c", "a"),
            sortedPetActivities(listOf(first, later.copy(id = "c"), later)).map { it.id })
        assertEquals(first, lastPetActivity(listOf(first), listOf("breakfast", "dinner")))
        assertNull(lastPetActivity(listOf(first), listOf("morning_walk", "night_walk")))
    }

    @Test
    fun lastWalkAndMealExcludeCorrectedCompletionsEvenWithEqualTimestamps() {
        val older = PetActivityRecord("older", "breakfast", true, "ben", "Ben", "2026-12-05", 1L)
        val meal = older.copy(id = "meal", day = "2026-12-06", atMillis = 2L)
        val correction = meal.copy(id = "correction", checked = false, uid = "bob", by = "Bob", previousId = meal.id)
        val walk = meal.copy(id = "walk", key = "morning_walk", atMillis = 3L)
        val history = listOf(meal, correction, older, walk)
        assertEquals(older, lastPetActivity(history, listOf("breakfast", "dinner")))
        assertEquals(walk, lastPetActivity(history, listOf("morning_walk", "night_walk")))
        assertNull(lastPetActivity(listOf(meal, correction), listOf("breakfast")))
        val redone = meal.copy(id = "redone", atMillis = 4L, previousId = correction.id)
        assertEquals(redone, lastPetActivity(history + redone, listOf("breakfast", "dinner")))
    }

    @Test
    fun appointmentsSortByDateThenTime() {
        val items = sortedAppointments(listOf(
            AppointmentItem("c", "Later", "Jan. 2", "9:00 AM", dateKey = "2027-01-02", timeKey = "09:00"),
            AppointmentItem("a", "Soon", "Dec. 5", "4:00 PM", dateKey = "2026-12-05", timeKey = "16:00"),
            AppointmentItem("b", "Morning", "Dec. 5", "9:00 AM", dateKey = "2026-12-05", timeKey = "09:00"),
            AppointmentItem("e", "Unknown", "sometime", "later")
        ))
        assertEquals(listOf("b", "a", "c", "e"), items.map { it.id })
        assertEquals("2026-10-02", inferDateKey("Oct. 2", 2026))
        assertEquals("2026-10-12", inferDateKey("Oct. 12", 2026))
        assertEquals("2026-11-01", inferDateKey("Nov. 1, 2026", 1999))
        assertEquals("09:00", inferTimeKey("9:00 AM"))
        assertEquals("14:00", inferTimeKey("2:00 PM"))
        assertEquals("09:00", inferTimeKey("9:00"))
    }
}
