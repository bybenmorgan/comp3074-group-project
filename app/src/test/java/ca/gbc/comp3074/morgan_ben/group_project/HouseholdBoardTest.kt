package ca.gbc.comp3074.morgan_ben.group_project

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HouseholdBoardTest {
    @Test
    fun choresKeepMemberWrittenFieldsAndIgnoreBlankTitles() {
        val chore = parseChore("chore-1", mapOf("title" to "Sweep", "assigneeUid" to "bob", "done" to true), 5)
        assertEquals(ChoreItem("chore-1", "Sweep", "bob", "", true, 5), chore)
        assertNull(parseChore("blank", mapOf("title" to "  ")))
        assertNull(parseChore("", mapOf("title" to "Sweep")))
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
        val today = "2026-12-06"
        val pet = parsePetCare(mapOf(
            "day" to today,
            HouseholdRepository.PET_MORNING_WALK to true,
            "${HouseholdRepository.PET_MORNING_WALK}By" to "alex@home.test",
            "${HouseholdRepository.PET_MORNING_WALK}At" to 1_700_000_000_000L,
            HouseholdRepository.PET_DINNER to true,
            "extra" to true
        ), today)
        assertTrue(pet.checked(HouseholdRepository.PET_MORNING_WALK))
        assertEquals("alex@home.test", pet.task(HouseholdRepository.PET_MORNING_WALK).by)
        assertEquals("alex", petActorName(pet.task(HouseholdRepository.PET_MORNING_WALK).by))
        assertEquals(1_700_000_000_000L, pet.task(HouseholdRepository.PET_MORNING_WALK).atMillis)
        assertFalse(pet.checked(HouseholdRepository.PET_NIGHT_WALK))
        assertTrue(pet.with(HouseholdRepository.PET_BREAKFAST, true, "Ben", 5).checked(
            HouseholdRepository.PET_BREAKFAST
        ))
        assertEquals(PetCareState(day = today), parsePetCare(null, today))
        assertFalse(parsePetCare(mapOf(
            "day" to "2026-12-05",
            HouseholdRepository.PET_MORNING_WALK to true,
            "${HouseholdRepository.PET_MORNING_WALK}By" to "Alex"
        ), today).checked(HouseholdRepository.PET_MORNING_WALK))
        assertTrue(validPetTask(HouseholdRepository.PET_NIGHT_WALK))
        assertFalse(validPetTask("bath"))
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
        val inferred = sortedAppointments(listOf(
            AppointmentItem("d", "Dec", "Dec. 6", "1:00 PM"),
            AppointmentItem("o", "Oct", "Oct. 12", "9:00 AM"),
            AppointmentItem("p", "Early Oct", "Oct. 2", "9:00")
        ))
        assertEquals(listOf("p", "o", "d"), inferred.map { it.id })
        assertEquals("2026-10-02", inferDateKey("Oct. 2", 2026))
        assertEquals("2026-10-12", inferDateKey("Oct. 12", 2026))
        assertEquals("2026-11-01", inferDateKey("Nov. 1, 2026", 1999))
        assertEquals("09:00", inferTimeKey("9:00 AM"))
        assertEquals("14:00", inferTimeKey("2:00 PM"))
        assertEquals("00:00", inferTimeKey("12:00 AM"))
        assertEquals("09:00", inferTimeKey("9:00"))
        assertEquals("Dec. 6, 2026", formatDateKey("2026-12-06"))
    }
}
