package ca.gbc.comp3074.morgan_ben.group_project

import java.text.DateFormat
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.GregorianCalendar
import java.util.Locale
import java.util.TimeZone

internal const val MAX_HOUSEHOLD_LIST = 100
internal const val RECENT_PET_ACTIVITIES = 30L
internal val petTaskKeys = listOf(
    HouseholdRepository.PET_MORNING_WALK, HouseholdRepository.PET_NIGHT_WALK,
    HouseholdRepository.PET_BREAKFAST, HouseholdRepository.PET_DINNER,
    HouseholdRepository.PET_MEDICATION
)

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
    val createdAtMillis: Long = 0,
    val dateKey: String = "",
    val timeKey: String = ""
)

data class PetTaskRecord(
    val done: Boolean = false,
    val by: String = "",
    val atMillis: Long = 0
)

data class PetCareState(
    val day: String = "",
    val morningWalk: PetTaskRecord = PetTaskRecord(),
    val nightWalk: PetTaskRecord = PetTaskRecord(),
    val breakfast: PetTaskRecord = PetTaskRecord(),
    val dinner: PetTaskRecord = PetTaskRecord(),
    val medication: PetTaskRecord = PetTaskRecord()
) {
    fun task(key: String): PetTaskRecord = when (key) {
        HouseholdRepository.PET_MORNING_WALK -> morningWalk
        HouseholdRepository.PET_NIGHT_WALK -> nightWalk
        HouseholdRepository.PET_BREAKFAST -> breakfast
        HouseholdRepository.PET_DINNER -> dinner
        HouseholdRepository.PET_MEDICATION -> medication
        else -> PetTaskRecord()
    }

    fun checked(key: String): Boolean = task(key).done

    fun with(key: String, checked: Boolean, by: String = "", atMillis: Long = 0): PetCareState {
        val record = if (checked) PetTaskRecord(true, by, atMillis) else PetTaskRecord()
        return when (key) {
            HouseholdRepository.PET_MORNING_WALK -> copy(morningWalk = record)
            HouseholdRepository.PET_NIGHT_WALK -> copy(nightWalk = record)
            HouseholdRepository.PET_BREAKFAST -> copy(breakfast = record)
            HouseholdRepository.PET_DINNER -> copy(dinner = record)
            HouseholdRepository.PET_MEDICATION -> copy(medication = record)
            else -> this
        }
    }
}

data class PetActivityRecord(
    val id: String,
    val key: String,
    val checked: Boolean,
    val uid: String,
    val by: String,
    val day: String,
    val atMillis: Long,
    val previousId: String = ""
)

internal fun parsePetActivity(id: String, data: Map<String, Any?>): PetActivityRecord? {
    val key = data["key"] as? String ?: return null
    val checked = data["checked"] as? Boolean ?: return null
    val uid = data["uid"] as? String ?: return null
    val by = data["by"] as? String ?: return null
    val day = data["day"] as? String ?: return null
    val at = data["at"] as? Long ?: return null
    val previousId = data["previousId"] as? String ?: return null
    if (id.isBlank() || !validPetTask(key) || uid.isBlank() || !validListText(by, 320)
        || !validDateKey(day) || at <= 0 || previousId == id) return null
    return PetActivityRecord(id, key, checked, uid, by, day, at, previousId)
}

internal fun sortedPetActivities(items: List<PetActivityRecord>): List<PetActivityRecord> =
    items.sortedWith(compareByDescending<PetActivityRecord> { it.atMillis }.thenBy { it.id })

internal fun lastPetActivity(items: List<PetActivityRecord>, keys: List<String>): PetActivityRecord? {
    val corrected = items.filter { !it.checked }.map { it.previousId }.toSet()
    return sortedPetActivities(items).firstOrNull { it.checked && it.key in keys && it.id !in corrected }
}

data class HouseholdBoard(
    val chores: List<ChoreItem> = emptyList(),
    val groceries: List<GroceryItem> = emptyList(),
    val appointments: List<AppointmentItem> = emptyList(),
    val pet: PetCareState = PetCareState(),
    val petHistory: List<PetActivityRecord> = emptyList()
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
    val dateKey = (data["dateKey"] as? String)?.takeIf(::validDateKey).orEmpty()
    val timeKey = (data["timeKey"] as? String)?.takeIf(::validTimeKey).orEmpty()
    return AppointmentItem(id, title.trim(), date, time, createdAtMillis, dateKey, timeKey)
}

internal fun parsePetCare(data: Map<String, Any?>?, today: String): PetCareState {
    if (data == null || data["day"] != today) return PetCareState(day = today)
    fun record(key: String): PetTaskRecord {
        if (data[key] as? Boolean != true) return PetTaskRecord()
        val by = (data["${key}By"] as? String)?.trim()?.take(320).orEmpty()
        val at = data["${key}At"] as? Long ?: 0L
        return PetTaskRecord(true, by, at)
    }
    return PetCareState(
        day = today,
        morningWalk = record(HouseholdRepository.PET_MORNING_WALK),
        nightWalk = record(HouseholdRepository.PET_NIGHT_WALK),
        breakfast = record(HouseholdRepository.PET_BREAKFAST),
        dinner = record(HouseholdRepository.PET_DINNER),
        medication = record(HouseholdRepository.PET_MEDICATION)
    )
}

internal fun sortedChores(items: List<ChoreItem>): List<ChoreItem> =
    items.sortedWith(compareBy<ChoreItem> { it.dueDateMillis ?: Long.MAX_VALUE }
        .thenBy { it.createdAtMillis }.thenBy { it.id })

internal fun sortedGroceries(items: List<GroceryItem>): List<GroceryItem> =
    items.sortedWith(compareBy<GroceryItem> { it.createdAtMillis }.thenBy { it.id })

internal fun sortedAppointments(items: List<AppointmentItem>): List<AppointmentItem> =
    items.sortedWith(compareBy<AppointmentItem> { it.sortDate() }.thenBy { it.sortTime() }.thenBy { it.id })

internal fun validDateKey(value: String): Boolean = value.matches(Regex("\\d{4}-\\d{2}-\\d{2}"))

internal fun validTimeKey(value: String): Boolean = value.matches(Regex("\\d{2}:\\d{2}"))

internal fun inferDateKey(text: String, year: Int): String {
    val trimmed = text.trim()
    if (validDateKey(trimmed)) return trimmed
    listOf("MMM. d, yyyy", "MMM d, yyyy", "MMMM d, yyyy", "M/d/yyyy").forEach { pattern ->
        datedKey(pattern, trimmed)?.let { return it }
    }
    listOf("MMM. d", "MMM d", "MMMM d").forEach { pattern ->
        datedKey(pattern, trimmed, year)?.let { return it }
    }
    return ""
}

internal fun inferTimeKey(text: String): String {
    val trimmed = text.trim()
    if (validTimeKey(trimmed)) return trimmed
    listOf("h:mm a", "h:mma", "H:mm").forEach { pattern ->
        val parsed = runCatching {
            java.text.SimpleDateFormat(pattern, java.util.Locale.US).apply { isLenient = false }.parse(trimmed)
        }.getOrNull() ?: return@forEach
        val calendar = java.util.Calendar.getInstance()
        calendar.time = parsed
        return "%02d:%02d".format(
            calendar.get(java.util.Calendar.HOUR_OF_DAY),
            calendar.get(java.util.Calendar.MINUTE)
        )
    }
    return ""
}

internal fun formatTimeKey(timeKey: String): String {
    if (!validTimeKey(timeKey)) return timeKey
    val parts = timeKey.split(":")
    val calendar = java.util.Calendar.getInstance()
    calendar.set(java.util.Calendar.HOUR_OF_DAY, parts[0].toInt())
    calendar.set(java.util.Calendar.MINUTE, parts[1].toInt())
    calendar.set(java.util.Calendar.SECOND, 0)
    return java.text.SimpleDateFormat("h:mm a", java.util.Locale.US).format(calendar.time)
}

internal fun appointmentDateKey(item: AppointmentItem): String =
    item.dateKey.ifBlank { inferDateKey(item.date, java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)) }

private fun AppointmentItem.sortDate(): String = appointmentDateKey(this).ifBlank { "9999-99-99" }

private fun AppointmentItem.sortTime(): String = timeKey.ifBlank { inferTimeKey(time) }.ifBlank { "99:99" }

private fun datedKey(pattern: String, text: String, year: Int? = null): String? {
    val format = java.text.SimpleDateFormat(pattern, java.util.Locale.US).apply { isLenient = false }
    val parsed = runCatching { format.parse(text) }.getOrNull() ?: return null
    val calendar = java.util.Calendar.getInstance()
    calendar.time = parsed
    val resolvedYear = year ?: calendar.get(java.util.Calendar.YEAR)
    return "%04d-%02d-%02d".format(
        resolvedYear,
        calendar.get(java.util.Calendar.MONTH) + 1,
        calendar.get(java.util.Calendar.DAY_OF_MONTH)
    )
}

internal fun validPetTask(key: String): Boolean = key in petTaskKeys
