package keep.jack.com.processkeep.compat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 覆盖 Android 7.0 (API 24) 至 Android 17 (API 37) 关键版本节点的兼容策略矩阵单元测试。
 */
class KeepAliveCompatibilityTest {

    @Test
    fun api24_nougat_usesLegacyServiceStartWithoutChannel() {
        val profile = KeepAliveCompatibility.resolveProfile(24)

        assertEquals("Android 7.0 (Nougat)", profile.androidReleaseName)
        assertFalse(profile.requiresForegroundServiceStart)
        assertFalse(profile.requiresNotificationChannel)
        assertFalse(profile.hasUidCgroupProcessKill)
        assertFalse(profile.supportsExitReasonDiagnostics)
        assertFalse(profile.hasBackgroundFgsStartRestriction)
        assertFalse(profile.requiresRuntimeNotificationPermission)
        assertFalse(profile.requiresExplicitFgsSpecialUseType)
        assertFalse(profile.hasBootFgsAndTimeoutHardening)
        assertFalse(profile.hasConcurrentJobQuotaEnforcement)
        assertFalse(profile.hasStrictWiuAndMemoryLimiter)
        assertTrue(profile.activeStrategies.any { it.contains("API 24-25") })
    }

    @Test
    fun api26_oreo_enablesForegroundServiceStartAndChannel() {
        val profile = KeepAliveCompatibility.resolveProfile(26)

        assertEquals("Android 8.0 (Oreo)", profile.androidReleaseName)
        assertTrue(profile.requiresForegroundServiceStart)
        assertTrue(profile.requiresNotificationChannel)
        assertFalse(profile.hasUidCgroupProcessKill)
        assertTrue(profile.activeStrategies.any { it.contains("startForegroundService") })
    }

    @Test
    fun api29_and_api30_enableCgroupMitigationAndExitDiagnostics() {
        val api29 = KeepAliveCompatibility.resolveProfile(29)
        assertEquals("Android 10 (Quince Tart)", api29.androidReleaseName)
        assertTrue(api29.hasUidCgroupProcessKill)
        assertFalse(api29.supportsExitReasonDiagnostics)

        val api30 = KeepAliveCompatibility.resolveProfile(30)
        assertEquals("Android 11 (Red Velvet Cake)", api30.androidReleaseName)
        assertTrue(api30.hasUidCgroupProcessKill)
        assertTrue(api30.supportsExitReasonDiagnostics)
    }

    @Test
    fun api31_and_api33_enableBackgroundFgsRestrictionAndNotificationPermission() {
        val api31 = KeepAliveCompatibility.resolveProfile(31)
        assertEquals("Android 12 (Snow Cone)", api31.androidReleaseName)
        assertTrue(api31.hasBackgroundFgsStartRestriction)
        assertFalse(api31.requiresRuntimeNotificationPermission)

        val api33 = KeepAliveCompatibility.resolveProfile(33)
        assertEquals("Android 13 (Tiramisu)", api33.androidReleaseName)
        assertTrue(api33.hasBackgroundFgsStartRestriction)
        assertTrue(api33.requiresRuntimeNotificationPermission)
        assertFalse(api33.requiresExplicitFgsSpecialUseType)
    }

    @Test
    fun api34_and_api35_enableSpecialUseFgsAndBootTimeoutHardening() {
        val api34 = KeepAliveCompatibility.resolveProfile(34)
        assertEquals("Android 14 (Upside Down Cake)", api34.androidReleaseName)
        assertTrue(api34.requiresExplicitFgsSpecialUseType)
        assertFalse(api34.hasBootFgsAndTimeoutHardening)

        val api35 = KeepAliveCompatibility.resolveProfile(35)
        assertEquals("Android 15 (Vanilla Ice Cream)", api35.androidReleaseName)
        assertTrue(api35.requiresExplicitFgsSpecialUseType)
        assertTrue(api35.hasBootFgsAndTimeoutHardening)
        assertFalse(api35.hasConcurrentJobQuotaEnforcement)
    }

    @Test
    fun api36_and_api37_enableJobQuotaAndStrictWiuMemoryLimiter() {
        val api36 = KeepAliveCompatibility.resolveProfile(36)
        assertEquals("Android 16 (Baklava)", api36.androidReleaseName)
        assertTrue(api36.hasConcurrentJobQuotaEnforcement)
        assertFalse(api36.hasStrictWiuAndMemoryLimiter)

        val api37 = KeepAliveCompatibility.resolveProfile(37)
        assertEquals("Android 17 (Cinnamon Bun)", api37.androidReleaseName)
        assertTrue(api37.hasConcurrentJobQuotaEnforcement)
        assertTrue(api37.hasStrictWiuAndMemoryLimiter)
        assertTrue(api37.activeStrategies.any { it.contains("MemoryLimiter") })

        val api38 = KeepAliveCompatibility.resolveProfile(38)
        assertEquals("Android API 38 (Future)", api38.androidReleaseName)
        assertTrue(api38.hasStrictWiuAndMemoryLimiter)
    }
}
