package com.bluewink.android

import com.bluewink.android.api.ApiUtils
import com.bluewink.android.model.AppConfig
import com.bluewink.android.model.AppTheme
import com.bluewink.android.model.DarkModePreference
import com.bluewink.android.model.DistanceUnit
import com.bluewink.android.security.LogRedactor
import com.bluewink.android.storage.BluewinkStorage
import com.bluewink.android.storage.InMemoryKeyValueStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogRedactorTest {
    @Test
    fun redactsSensitiveJsonFieldsWhilePreservingNonSensitiveOnes() {
        val input = """{"username":"a@b.com","password":"pw","blueLinkServicePin":"1234","otp":"999999","xid":"x1","statusCode":200}"""
        val redacted = LogRedactor.redactBody(input)

        assertFalse(redacted.contains("a@b.com"))
        assertFalse(redacted.contains("pw"))
        assertFalse(redacted.contains("1234"))
        assertFalse(redacted.contains("999999"))
        assertFalse(redacted.contains("x1"))
        assertTrue(redacted.contains("\"statusCode\":200"))
    }

    @Test
    fun redactsFormEncodedSecretsAndUrls() {
        val form = LogRedactor.redactBody("grant_type=authorization_code&code=secret-code&client_id=abc")
        assertEquals("grant_type=authorization_code&code=[REDACTED]&client_id=abc", form)

        val emailUrl = LogRedactor.redactUrl("https://api.example.com/ac/v2/enrollment/details/user%2B1%40example.com?token=xyz")
        assertEquals("https://api.example.com/ac/v2/enrollment/details/[REDACTED]?token=[REDACTED]", emailUrl)
    }

    @Test
    fun formatsTimeZoneOffsetsAndConvertsDistance() {
        assertEquals("-10:00", ApiUtils.formatTimeZoneFull(-10 * 3600))
        assertEquals("+10:00", ApiUtils.formatTimeZoneFull(10 * 3600))
        assertEquals("+05:30", ApiUtils.formatTimeZoneFull(5 * 3600 + 30 * 60))
        assertEquals("+00:00", ApiUtils.formatTimeZoneFull(0))
        assertEquals("-10", ApiUtils.formatTimeZoneOffset(-10 * 3600))
        assertEquals("+5", ApiUtils.formatTimeZoneOffset(5 * 3600 + 30 * 60))

        assertEquals(62, ApiUtils.convertDistance(100.0, DistanceUnit.KM, DistanceUnit.MI))
        assertEquals(160, ApiUtils.convertDistance(100.0, DistanceUnit.MI, DistanceUnit.KM))
    }

    @Test
    fun storagePersistsAllThemesAndDarkModePreferences() {
        val storage = BluewinkStorage(InMemoryKeyValueStore())
        for (theme in AppTheme.entries) {
            for (mode in DarkModePreference.entries) {
                storage.saveConfig(AppConfig(theme = theme, darkMode = mode))
                val loaded = storage.loadConfig()
                assertNotNull(loaded)
                assertEquals(theme, loaded!!.theme)
                assertEquals(mode, loaded.darkMode)
            }
        }
    }
}
