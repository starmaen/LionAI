package com.lion.ai

import org.junit.Test
import android.content.SharedPreferences
import com.lion.ai.agent.*

// This test double intentionally ignores listeners and applies edits immediately.
@Suppress("EmptyElseBlock", "EmptyFunctionBlock")
private class FakeCommsPrefs : SharedPreferences {
    private val data = mutableMapOf<String, Any>()
    override fun getAll(): MutableMap<String, *> = data.toMutableMap()
    override fun getString(key: String?, defValue: String?): String? = data[key] as? String ?: defValue
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = (data[key] as? Set<String>)?.toMutableSet() ?: defValues
    override fun getInt(key: String?, defValue: Int) = data[key] as? Int ?: defValue
    override fun getLong(key: String?, defValue: Long) = data[key] as? Long ?: defValue
    override fun getFloat(key: String?, defValue: Float) = data[key] as? Float ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean) = data[key] as? Boolean ?: defValue
    override fun contains(key: String?) = data.containsKey(key)
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun edit(): SharedPreferences.Editor = Ed()
    inner class Ed : SharedPreferences.Editor {
        override fun putString(k: String?, v: String?): SharedPreferences.Editor { if (k != null) { if (v == null) data.remove(k) else data[k] = v }; return this }
        override fun putStringSet(k: String?, v: MutableSet<String>?): SharedPreferences.Editor { if (k != null && v != null) data[k] = v.toSet(); return this }
        override fun putInt(k: String?, v: Int): SharedPreferences.Editor { if (k != null) data[k] = v; return this }
        override fun putLong(k: String?, v: Long): SharedPreferences.Editor { if (k != null) data[k] = v; return this }
        override fun putFloat(k: String?, v: Float): SharedPreferences.Editor { if (k != null) data[k] = v; return this }
        override fun putBoolean(k: String?, v: Boolean): SharedPreferences.Editor { if (k != null) data[k] = v; return this }
        override fun remove(k: String?): SharedPreferences.Editor { data.remove(k); return this }
        override fun clear(): SharedPreferences.Editor { data.clear(); return this }
        override fun commit() = true
        override fun apply() {}
    }
}
class ActionLogStateTest {
 @Test fun savesTrackedPartsAndReplies() {
 val p = FakeCommsPrefs()
 check(!ActionLog.sameNumber("123", "99123"))
 val a = ActionLog.add(p, ActionLogEntry(id=5, kind=ActionKind.SMS, number="123456789", message="hello", at=1000))
 val b = ActionLog.add(p, ActionLogEntry(id=5, kind=ActionKind.SMS, number="987654321", message="hello", at=1000))
 check(a != b)
 ActionLog.initSmsParts(p, a, 2)
 ActionLog.recordSmsPart(p, a, 0, false, true, "ok")
 check(ActionLog.list(p).first{it.id==a}.status == LogStatus.SENDING)
 ActionLog.recordSmsPart(p, a, 1, false, false, "failure")
 ActionLog.recordSmsPart(p, a, 1, false, true, "late success")
 check(ActionLog.list(p).first{it.id==a}.status == LogStatus.FAILED)
 check(ActionLog.attachReply(p, "123456789", "reply1", 2000))
 check(ActionLog.attachReply(p, "123456789", "reply2", 3000))
 check(!ActionLog.attachReply(p, "000111222", "unrelated", 3000))
 check(ActionLog.list(p).count{it.direction==LogDirection.IN} == 2)
 }
}
