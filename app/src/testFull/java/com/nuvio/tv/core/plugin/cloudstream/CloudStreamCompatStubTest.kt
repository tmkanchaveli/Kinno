package com.nuvio.tv.core.plugin.cloudstream

import android.app.Activity
import com.lagradost.cloudstream3.CommonActivity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class CloudStreamCompatStubTest {
    @Test
    fun `plugin lifecycle type check resolves without matching host activity`() {
        val stub = Class.forName("com.lagradost.cloudstream3.MainActivity")
        assertFalse(Activity::class.java.isAssignableFrom(stub))
    }

    @Test
    fun `legacy and newer plugin method signatures resolve`() {
        val type = CommonActivity::class.java
        type.getField("activity")
        assertNull(type.getMethod("getActivity").invoke(CommonActivity))
        type.getMethod("setActivity", Activity::class.java)
        type.getMethod("showToast", String::class.java, Int::class.javaPrimitiveType)
            .invoke(CommonActivity, "legacy", 0)
        type.getMethod("showToast", String::class.java, Int::class.javaObjectType)
            .invoke(CommonActivity, "new", null)
        type.getMethod("showToast", Activity::class.java, String::class.java, Int::class.javaObjectType)
            .invoke(CommonActivity, null, "new", null)
    }
}
