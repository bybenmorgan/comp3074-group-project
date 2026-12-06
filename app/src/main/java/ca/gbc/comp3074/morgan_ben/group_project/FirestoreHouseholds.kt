package ca.gbc.comp3074.morgan_ben.group_project

import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source

class FirestoreHouseholds(private val uid: String) {
    private val db = FirebaseFirestore.getInstance()
    private val households = db.collection("households")
    private val account = db.collection("users").document(uid)

    fun load(): Task<HouseholdMembership> {
        val list = households.whereArrayContains("memberUids", uid).get(Source.SERVER)
        val selection = account.get(Source.SERVER)
        return Tasks.whenAll(list, selection).continueWithTask {
            if (!it.isSuccessful) return@continueWithTask Tasks.forException(
                list.exception ?: selection.exception ?: it.exception!!
            )
            val displayName = selection.result.getString("displayName")
            val joined = list.result.documents.map { doc ->
                loadMembers(Household(
                    doc.id, doc.getString("name").orEmpty(),
                    doc.getBoolean("hasPet") ?: false, doc.getString("petName").orEmpty(),
                    (doc.get("memberUids") as? List<*>)?.filterIsInstance<String>().orEmpty(),
                    creatorUid = doc.getString("creatorUid")
                ), displayName)
            }
            val savedId = selection.result.getString("activeHouseholdId")
            Tasks.whenAll(joined).continueWithTask membersLoaded@ { loaded ->
                if (!loaded.isSuccessful) return@membersLoaded Tasks.forException(
                    joined.firstOrNull { !it.isSuccessful }?.exception ?: loaded.exception!!
                )
                val result = resolveMembership(uid, joined.map { it.result }, savedId, displayName)
                if (savedId == result.activeId) Tasks.forResult(result)
                else select(result.activeId).continueWith { saved ->
                    if (!saved.isSuccessful) throw saved.exception!!
                    result
                }
            }
        }
    }

    private fun loadMembers(household: Household, displayName: String?): Task<Household> {
        val members = households.document(household.id).collection("members")
        return members.get(Source.SERVER).continueWithTask { loaded ->
            if (!loaded.isSuccessful) return@continueWithTask Tasks.forException(loaded.exception!!)
            val labels = loaded.result.documents.mapNotNull { doc ->
                (doc.get("label") as? String)?.let { doc.id to it }
            }.toMap()
            val names = loaded.result.documents.mapNotNull { doc ->
                doc.getString("displayName")?.let { doc.id to it }
            }.toMap()
            if (uid in labels && names[uid] == displayName) {
                Tasks.forResult(household.copy(memberLabels = labels, memberDisplayNames = names))
            } else db.runTransaction { transaction ->
                checkAccount()
                val profile = transaction.get(account)
                val own = members.document(uid)
                val data = memberData(profile.getString("displayName"))
                transaction.set(own, data)
                household.copy(
                    memberLabels = labels + (uid to data.getValue("label")),
                    memberDisplayNames = (names - uid) + data["displayName"]?.let { mapOf(uid to it) }.orEmpty()
                )
            }
        }
    }

    fun create(name: String, hasPet: Boolean, petName: String): Task<Unit> {
        require(validHouseholdName(name))
        require(petName.length <= 80)
        val household = households.document()
        return db.runTransaction { transaction ->
            checkAccount()
            val profile = transaction.get(account)
            transaction.set(household, mapOf(
                "name" to name, "hasPet" to hasPet, "petName" to petName,
                "memberUids" to listOf(uid), "creatorUid" to uid
            ))
            transaction.set(account, mapOf("activeHouseholdId" to household.id), SetOptions.merge())
            transaction.set(household.collection("members").document(uid), memberData(profile.getString("displayName")))
            Unit
        }
    }

    fun join(code: String): Task<Unit> {
        require(validInviteCode(code))
        // reading the private account makes this an online transacton even before membership exists
        return db.runTransaction { transaction ->
            checkAccount()
            val profile = transaction.get(account)
            transaction.update(households.document(code), "memberUids", FieldValue.arrayUnion(uid))
            transaction.set(account, mapOf("activeHouseholdId" to code), SetOptions.merge())
            transaction.set(households.document(code).collection("members").document(uid),
                memberData(profile.getString("displayName")))
            Unit
        }
    }

    fun saveProfile(name: String): Task<Unit> {
        val displayName = requireNotNull(normalizedDisplayName(name))
        return households.whereArrayContains("memberUids", uid).get(Source.SERVER).continueWithTask { loaded ->
            if (!loaded.isSuccessful) return@continueWithTask Tasks.forException(loaded.exception!!)
            db.runTransaction { transaction ->
                checkAccount()
                transaction.get(account)
                val joined = loaded.result.documents.map { transaction.get(it.reference) }
                    .filter { (it.get("memberUids") as? List<*>)?.contains(uid) == true }
                transaction.set(account, mapOf("displayName" to displayName), SetOptions.merge())
                joined.forEach { household ->
                    transaction.set(household.reference.collection("members").document(uid), memberData(displayName))
                }
                Unit
            }
        }
    }

    fun select(id: String?): Task<Unit> = db.runTransaction { transaction ->
        checkAccount()
        transaction.get(account)
        transaction.set(account, mapOf("activeHouseholdId" to id), SetOptions.merge())
        Unit
    }

    fun leave(id: String): Task<Unit> = db.runTransaction { transaction ->
        checkAccount()
        val user = transaction.get(account)
        val household = households.document(id)
        val data = transaction.get(household)
        check((data.get("memberUids") as? List<*>)?.contains(uid) == true)
        transaction.update(household, "memberUids", FieldValue.arrayRemove(uid))
        if (user.getString("activeHouseholdId") == id) {
            transaction.set(account, mapOf("activeHouseholdId" to null), SetOptions.merge())
        }
        Unit
    }

    fun rename(id: String, name: String): Task<Unit> {
        val normalized = requireNotNull(normalizedHouseholdName(name))
        return db.runTransaction { transaction ->
            checkAccount()
            transaction.get(account)
            transaction.update(households.document(id), "name", normalized)
            Unit
        }
    }

    fun updatePet(id: String, hasPet: Boolean, petName: String): Task<Unit> {
        require(petName.length <= 80)
        return db.runTransaction { transaction ->
            checkAccount()
            transaction.get(account)
            transaction.update(households.document(id), mapOf("hasPet" to hasPet, "petName" to petName))
            Unit
        }
    }

    private fun memberData(displayName: String?): Map<String, String> {
        checkAccount()
        val data = mutableMapOf("label" to checkNotNull(FirebaseAuth.getInstance().currentUser?.email))
        if (displayName != null) data["displayName"] = displayName
        return data
    }

    private fun checkAccount() {
        check(FirebaseAuth.getInstance().currentUser?.uid == uid) { "Account changed" }
    }
}
