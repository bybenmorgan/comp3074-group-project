package ca.gbc.comp3074.morgan_ben.group_project

import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import java.util.GregorianCalendar
import java.util.TimeZone

internal const val MAX_HOUSEHOLD_LIST = 100

data class ChoreItem(
    val id: String,
    val title: String,
    val assignee: String,
    val due: String,
    val done: Boolean,
    val createdAtMillis: Long = 0,
    val assigneeUid: String? = null,
    val dueDateMillis: Long? = null,
    val repeat: String = "none",
    val occurrence: Long = 0
) {
    fun assigneeName(members: List<HouseholdMember>): String =
        members.firstOrNull { it.uid == assigneeUid }?.name ?: assignee

    fun dueText(): String = dueDateMillis?.let(::choreDateText) ?: due
}

internal fun choreDateText(millis: Long): String =
    DateFormat.getDateInstance(DateFormat.MEDIUM).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }.format(Date(millis))

internal fun choreDate(year: Int, month: Int, day: Int): Long? = try {
    GregorianCalendar(TimeZone.getTimeZone("UTC")).apply {
        clear()
        isLenient = false
        set(year, month, day)
    }.timeInMillis.takeIf { year in 1970..9998 }
} catch (exception: IllegalArgumentException) {
    null
}

internal fun validChoreDate(millis: Long?): Boolean =
    millis != null && millis >= 0 && millis < 253370764800000L && millis % 86_400_000L == 0L

internal fun validChoreRepeat(repeat: String): Boolean = repeat in listOf("none", "daily", "weekly")

internal fun choreCompletion(item: ChoreItem, done: Boolean, expectedOccurrence: Long): ChoreItem {
    if (item.repeat == "none") return item.copy(done = done)
    if (!done || item.occurrence != expectedOccurrence) return item
    check(validChoreDate(item.dueDateMillis) && validChoreRepeat(item.repeat))
    val nextDate = GregorianCalendar(TimeZone.getTimeZone("UTC")).apply {
        timeInMillis = item.dueDateMillis!!
        add(Calendar.DAY_OF_MONTH, if (item.repeat == "daily") 1 else 7)
    }.timeInMillis
    check(validChoreDate(nextDate))
    return item.copy(done = false, dueDateMillis = nextDate, occurrence = item.occurrence + 1)
}

data class GroceryItem(
    val id: String,
    val name: String,
    val checked: Boolean,
    val createdAtMillis: Long = 0
)

data class AppointmentItem(
    val id: String,
    val title: String,
    val date: String,
    val time: String,
    val createdAtMillis: Long = 0
)

data class PetCareState(
    val morningWalk: Boolean = false,
    val nightWalk: Boolean = false,
    val breakfast: Boolean = false,
    val dinner: Boolean = false
) {
    fun checked(key: String): Boolean = when (key) {
        HouseholdRepository.PET_MORNING_WALK -> morningWalk
        HouseholdRepository.PET_NIGHT_WALK -> nightWalk
        HouseholdRepository.PET_BREAKFAST -> breakfast
        HouseholdRepository.PET_DINNER -> dinner
        else -> false
    }

    fun with(key: String, checked: Boolean): PetCareState = when (key) {
        HouseholdRepository.PET_MORNING_WALK -> copy(morningWalk = checked)
        HouseholdRepository.PET_NIGHT_WALK -> copy(nightWalk = checked)
        HouseholdRepository.PET_BREAKFAST -> copy(breakfast = checked)
        HouseholdRepository.PET_DINNER -> copy(dinner = checked)
        else -> this
    }
}

data class HouseholdBoard(
    val chores: List<ChoreItem> = emptyList(),
    val groceries: List<GroceryItem> = emptyList(),
    val appointments: List<AppointmentItem> = emptyList(),
    val pet: PetCareState = PetCareState()
)

internal fun validListText(value: String, max: Int): Boolean =
    value.isNotBlank() && value.length <= max

internal fun parseChore(id: String, data: Map<String, Any?>, createdAtMillis: Long = 0): ChoreItem? {
    if (id.isEmpty()) return null
    val title = data["title"] as? String ?: return null
    if (!validListText(title, 120)) return null
    val assigneeUid = (data["assigneeUid"] as? String)?.takeIf { it.isNotBlank() }
    val assignee = (data["assigneeLabel"] as? String) ?: (data["assignee"] as? String) ?: assigneeUid.orEmpty()
    if (assignee.length > 320) return null
    val due = data["due"] as? String ?: ""
    if (due.length > 40) return null
    val dueDate = data["dueDate"] as? Long
    if (data["dueDate"] != null && !validChoreDate(dueDate)) return null
    val repeat = data["repeat"] as? String ?: "none"
    val occurrence = data["occurrence"] as? Long ?: 0
    if (!validChoreRepeat(repeat) || occurrence < 0 || (repeat != "none" && dueDate == null)) return null
    return ChoreItem(id, title.trim(), assignee, due, data["done"] as? Boolean ?: false,
        createdAtMillis, assigneeUid, dueDate, repeat, occurrence)
}

internal fun parseGrocery(id: String, data: Map<String, Any?>, createdAtMillis: Long = 0): GroceryItem? {
    if (id.isEmpty()) return null
    val name = data["name"] as? String ?: return null
    if (!validListText(name, 120)) return null
    return GroceryItem(id, name.trim(), data["checked"] as? Boolean ?: false, createdAtMillis)
}

internal fun parseAppointment(
    id: String,
    data: Map<String, Any?>,
    createdAtMillis: Long = 0
): AppointmentItem? {
    if (id.isEmpty()) return null
    val title = data["title"] as? String ?: return null
    if (!validListText(title, 120)) return null
    val date = data["date"] as? String ?: ""
    val time = data["time"] as? String ?: ""
    if (date.length > 40 || time.length > 40) return null
    return AppointmentItem(id, title.trim(), date, time, createdAtMillis)
}

internal fun parsePetCare(data: Map<String, Any?>?): PetCareState {
    fun flag(key: String) = data?.get(key) as? Boolean ?: false
    return PetCareState(
        flag(HouseholdRepository.PET_MORNING_WALK),
        flag(HouseholdRepository.PET_NIGHT_WALK),
        flag(HouseholdRepository.PET_BREAKFAST),
        flag(HouseholdRepository.PET_DINNER)
    )
}

internal fun sortedChores(items: List<ChoreItem>): List<ChoreItem> =
    items.sortedWith(compareBy<ChoreItem> { it.dueDateMillis ?: Long.MAX_VALUE }
        .thenBy { it.createdAtMillis }.thenBy { it.id })

internal fun sortedGroceries(items: List<GroceryItem>): List<GroceryItem> =
    items.sortedWith(compareBy<GroceryItem> { it.createdAtMillis }.thenBy { it.id })

internal fun sortedAppointments(items: List<AppointmentItem>): List<AppointmentItem> =
    items.sortedWith(compareBy<AppointmentItem> { it.createdAtMillis }.thenBy { it.id })

internal fun validPetTask(key: String): Boolean = key in setOf(
    HouseholdRepository.PET_MORNING_WALK,
    HouseholdRepository.PET_NIGHT_WALK,
    HouseholdRepository.PET_BREAKFAST,
    HouseholdRepository.PET_DINNER
)
