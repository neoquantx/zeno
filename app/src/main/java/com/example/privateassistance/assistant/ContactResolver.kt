package com.example.privateassistance.assistant

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Nickname
import android.provider.ContactsContract.CommonDataKinds.Phone
import androidx.core.content.ContextCompat

data class ContactNumber(
    val contactId: Long,
    val name: String,
    val number: String,
    val typeLabel: String,
)

/** Looks up contacts on the device. Nothing is cached or copied out of the contacts provider. */
class ContactResolver(private val context: Context) {

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED

    /** Numbers of the best-matching contact(s), or empty when nothing matches confidently. */
    fun find(spoken: String): List<ContactNumber> {
        if (!hasPermission()) return emptyList()
        val numbers = try { loadNumbers() } catch (e: SecurityException) { return emptyList() }
        if (numbers.isEmpty()) return emptyList()
        val nicknames = try { loadNicknames() } catch (e: SecurityException) { emptyMap() }

        val scoreByContact = numbers.map { it.contactId to it.name }.distinct().associate { (id, name) ->
            val names = listOf(name) + nicknames[id].orEmpty()
            id to names.maxOf { NameMatcher.score(spoken, it) }
        }
        val best = scoreByContact.values.maxOrNull() ?: 0
        if (best < NameMatcher.MIN_SCORE) return emptyList()
        val winners = scoreByContact.filterValues { it == best }.keys

        return numbers
            .filter { it.contactId in winners }
            .distinctBy { it.contactId to it.number.filter { ch -> ch.isDigit() || ch == '+' } }
            .sortedWith(compareBy({ it.name }, { if (it.typeLabel.equals("Mobile", ignoreCase = true)) 0 else 1 }))
    }

    private fun loadNumbers(): List<ContactNumber> {
        val projection = arrayOf(
            Phone.CONTACT_ID,
            Phone.DISPLAY_NAME_PRIMARY,
            Phone.NUMBER,
            Phone.TYPE,
            Phone.LABEL,
        )
        val result = mutableListOf<ContactNumber>()
        context.contentResolver.query(Phone.CONTENT_URI, projection, null, null, null)?.use { c ->
            val idCol = c.getColumnIndexOrThrow(Phone.CONTACT_ID)
            val nameCol = c.getColumnIndexOrThrow(Phone.DISPLAY_NAME_PRIMARY)
            val numberCol = c.getColumnIndexOrThrow(Phone.NUMBER)
            val typeCol = c.getColumnIndexOrThrow(Phone.TYPE)
            val labelCol = c.getColumnIndexOrThrow(Phone.LABEL)
            while (c.moveToNext()) {
                val name = c.getString(nameCol) ?: continue
                val number = c.getString(numberCol) ?: continue
                val label = try { Phone.getTypeLabel(context.resources, c.getInt(typeCol), c.getString(labelCol)).toString() } catch (e: Exception) { "" }
                result += ContactNumber(c.getLong(idCol), name, number.trim(), label)
            }
        }
        return result
    }

    private fun loadNicknames(): Map<Long, List<String>> {
        val map = mutableMapOf<Long, MutableList<String>>()
        context.contentResolver.query(
            ContactsContract.Data.CONTENT_URI,
            arrayOf(ContactsContract.Data.CONTACT_ID, Nickname.NAME),
            "${ContactsContract.Data.MIMETYPE} = ?",
            arrayOf(Nickname.CONTENT_ITEM_TYPE),
            null,
        )?.use { c ->
            val idCol = c.getColumnIndexOrThrow(ContactsContract.Data.CONTACT_ID)
            val nickCol = c.getColumnIndexOrThrow(Nickname.NAME)
            while (c.moveToNext()) {
                val nick = c.getString(nickCol) ?: continue
                map.getOrPut(c.getLong(idCol)) { mutableListOf() } += nick
            }
        }
        return map
    }

    companion object {
        fun lastDigits(number: String): String = number.filter { it.isDigit() }.takeLast(10)
    }
}
