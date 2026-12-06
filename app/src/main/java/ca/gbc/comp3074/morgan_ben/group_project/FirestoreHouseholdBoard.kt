package ca.gbc.comp3074.morgan_ben.group_project

import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.Transaction
import java.util.Date

class FirestoreHouseholdBoard(private val householdId: String, private val uid: String) {
    private val db = FirebaseFirestore.getInstance()
    private val household = db.collection("households").document(householdId)
    private val chores = household.collection("chores")
    private val groceries = household.collection("groceries")
    private val appointments = household.collection("appointments")
    private val pet = household.collection("petCare").document("daily")
    private val petHistory = household.collection("petHistory")

    fun newId(): String = chores.document().id

    fun load(includeChores: Boolean, includeGroceries: Boolean, includePet: Boolean): Task<HouseholdBoard> {
        val choreTask = if (includeChores) chores.get(Source.SERVER) else null
        val groceryTask = if (includeGroceries) groceries.get(Source.SERVER) else null
        val appointmentTask = if (includePet) appointments.get(Source.SERVER) else null
        val petTask = if (includePet) pet.get(Source.SERVER) else null
        val historyTask = if (includePet) petHistory.orderBy("at", Query.Direction.DESCENDING)
            .limit(RECENT_PET_ACTIVITIES).get(Source.SERVER) else null
        val requested = listOfNotNull(choreTask, groceryTask, appointmentTask, petTask, historyTask)
        return Tasks.whenAll(requested).continueWith { done ->
            if (!done.isSuccessful) {
                throw requested.firstNotNullOfOrNull { it.exception } ?: done.exception!!
            }
            HouseholdBoard(
                chores = choreTask?.result?.documents?.mapNotNull { it.toChore() }.orEmpty().let(::sortedChores),
                groceries = groceryTask?.result?.documents?.mapNotNull { it.toGrocery() }.orEmpty()
                    .let(::sortedGroceries),
                appointments = appointmentTask?.result?.documents?.mapNotNull { it.toAppointment() }.orEmpty()
                    .let(::sortedAppointments),
                pet = if (includePet) {
                    parsePetCare(petTask?.result?.toPetFields(), HouseholdRepository.todayKey())
                } else PetCareState(),
                petHistory = historyTask?.result?.documents?.mapNotNull { record ->
                    record.data?.let { fields ->
                        parsePetActivity(record.id, fields + ("at" to (fields["at"] as? Timestamp)?.toDate()?.time))
                    }
                }.orEmpty().let(::sortedPetActivities)
            )
        }
    }

    fun addChore(item: ChoreItem): Task<Unit> = write { transaction ->
        val document = chores.document(item.id)
        if (transaction.get(document).exists()) return@write
        val home = transaction.get(household)
        check(item.assigneeUid in (home.get("memberUids") as List<*>)) { "Assignee left the household" }
        check(validListText(item.title, 120) && validChoreDate(item.dueDateMillis) && validChoreRepeat(item.repeat))
        val member = transaction.get(household.collection("members").document(item.assigneeUid!!))
        val name = member.getString("displayName")?.takeIf { it.isNotBlank() }
            ?: member.getString("label") ?: item.assigneeUid
        transaction.set(document, mapOf(
            "title" to item.title,
            "assigneeUid" to item.assigneeUid,
            "assigneeLabel" to name,
            "dueDate" to Timestamp(Date(item.dueDateMillis!!)),
            "repeat" to item.repeat,
            "occurrence" to 0L,
            "done" to false,
            "createdAt" to FieldValue.serverTimestamp()
        ))
    }

    fun setChoreDone(id: String, done: Boolean, expectedOccurrence: Long): Task<Unit> = write { transaction ->
        val document = chores.document(id)
        val before = transaction.get(document).toChore() ?: error("Chore was removed or is invalid")
        val after = choreCompletion(before, done, expectedOccurrence)
        if (before == after) return@write
        if (before.repeat == "none") transaction.update(document, "done", after.done)
        else transaction.update(document, mapOf(
            "done" to false,
            "dueDate" to Timestamp(Date(after.dueDateMillis!!)),
            "occurrence" to after.occurrence
        ))
    }

    fun addGrocery(item: GroceryItem): Task<Unit> = write { transaction ->
        transaction.set(groceries.document(item.id), mapOf(
            "name" to item.name,
            "checked" to item.checked,
            "createdAt" to FieldValue.serverTimestamp()
        ))
    }

    fun setGroceryChecked(id: String, checked: Boolean): Task<Unit> = write { transaction ->
        val document = groceries.document(id)
        check(transaction.get(document).exists()) { "Grocery was removed" }
        transaction.update(document, "checked", checked)
    }

    fun renameGrocery(id: String, name: String): Task<Unit> = write { transaction ->
        check(validListText(name, 120))
        val document = groceries.document(id)
        check(transaction.get(document).exists()) { "Grocery was removed" }
        transaction.update(document, "name", name)
    }

    fun deleteGroceries(ids: List<String>): Task<Unit> = write { transaction ->
        check(ids.isNotEmpty() && ids.size <= MAX_HOUSEHOLD_LIST)
        val documents = ids.distinct().map { groceries.document(it) }
        val existing = documents.filter { transaction.get(it).exists() }
        existing.forEach { transaction.delete(it) }
    }

    fun setPetTask(operationId: String, day: String, key: String, checked: Boolean): Task<Unit> = write { transaction ->
        check(validPetTask(key))
        val activity = petHistory.document(operationId)
        if (transaction.get(activity).exists()) return@write
        check(day == HouseholdRepository.todayKey()) { "Day changed; discard and try again" }
        val snapshot = transaction.get(pet)
        val state = parsePetCare(snapshot.toPetFields(), day)
        if (state.checked(key) == checked) return@write
        val member = transaction.get(household.collection("members").document(uid))
        val by = member.getString("displayName")?.takeIf { it.isNotBlank() }
            ?: member.getString("label")?.takeIf { it.isNotBlank() }
            ?: FirebaseAuth.getInstance().currentUser?.email.orEmpty()
        check(validListText(by, 320))
        val previousId = if (snapshot.getString("day") == day) snapshot.getString("${key}ActivityId").orEmpty() else ""
        val byKey = "${key}By"
        val atKey = "${key}At"
        if (!snapshot.exists() || snapshot.getString("day") != day) {
            val data = mutableMapOf<String, Any>("day" to day, "lastActivityId" to operationId)
            petTaskKeys.forEach { data[it] = false }
            data[key] = checked
            data["${key}ActivityId"] = operationId
            if (checked) {
                data[byKey] = by
                data[atKey] = FieldValue.serverTimestamp()
            }
            transaction.set(pet, data)
        } else if (checked) {
            transaction.update(pet, mapOf(key to true, byKey to by, atKey to FieldValue.serverTimestamp(),
                "${key}ActivityId" to operationId, "lastActivityId" to operationId))
        } else {
            transaction.update(pet, mapOf(
                key to false,
                byKey to FieldValue.delete(),
                atKey to FieldValue.delete(),
                "${key}ActivityId" to operationId,
                "lastActivityId" to operationId
            ))
        }
        transaction.set(activity, mapOf(
            "key" to key, "checked" to checked, "uid" to uid, "by" to by,
            "day" to day, "at" to FieldValue.serverTimestamp(), "previousId" to previousId
        ))
    }

    fun addAppointment(item: AppointmentItem): Task<Unit> = write { transaction ->
        check(validDateKey(item.dateKey) && validTimeKey(item.timeKey))
        transaction.set(appointments.document(item.id), mapOf(
            "title" to item.title,
            "date" to item.date,
            "time" to item.time,
            "dateKey" to item.dateKey,
            "timeKey" to item.timeKey,
            "createdAt" to FieldValue.serverTimestamp()
        ))
    }

    private fun write(action: (Transaction) -> Unit): Task<Unit> =
        db.runTransaction { transaction ->
            check(FirebaseAuth.getInstance().currentUser?.uid == uid) { "Account changed" }
            val home = transaction.get(household)
            check(uid in (home.get("memberUids") as List<*>)) { "Membership changed" }
            action(transaction)
            Unit
        }

    private fun DocumentSnapshot.toChore(): ChoreItem? =
        data?.let { fields ->
            val date = fields["dueDate"]
            parseChore(id, fields + ("dueDate" to if (date is Timestamp) date.toDate().time else date), createdAtMillis())
        }

    private fun DocumentSnapshot.toGrocery(): GroceryItem? =
        data?.let { parseGrocery(id, it, createdAtMillis()) }

    private fun DocumentSnapshot.toAppointment(): AppointmentItem? =
        data?.let { parseAppointment(id, it, createdAtMillis()) }

    private fun DocumentSnapshot.createdAtMillis(): Long = getTimestamp("createdAt")?.toDate()?.time ?: 0L

    private fun DocumentSnapshot.toPetFields(): Map<String, Any?>? {
        val raw = data ?: return null
        val copy = raw.toMutableMap()
        petTaskKeys.forEach { key ->
            val at = copy["${key}At"]
            if (at is Timestamp) copy["${key}At"] = at.toDate().time
        }
        return copy
    }
}
