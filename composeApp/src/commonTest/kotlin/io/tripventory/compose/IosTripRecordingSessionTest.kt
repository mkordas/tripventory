package io.tripventory.compose

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IosTripRecordingSessionTest {
    private class Fixture {
        var requests = 0
        var starts = 0
        var stops = 0
        val samples = mutableListOf<DeviceLocationSample>()
        val errors = mutableListOf<DeviceLocationError>()
        val sample = DeviceLocationSample("fixture", "2024-01-01T00:00:00Z", 50.0, 20.0, 10.0)
        val session = IosTripRecordingSession({ requests++ }, { starts++ }, { stops++ })
        fun begin() = session.begin({ samples += it }, { errors += it })
    }

    @Test
    fun initialAuthorizationNeverRequestsOrStartsGps() = with(Fixture()) {
        IosTripAuthorization.entries.forEach(session::authorizationChanged)
        session.deliver(sample)
        assertEquals(0, requests)
        assertEquals(0, starts)
        assertEquals(0, stops)
        assertFalse(session.isCollecting)
        assertTrue(samples.isEmpty())
        assertTrue(errors.isEmpty())
    }

    @Test
    fun explicitRecordingRequestsWhenInUseOnceAndDeliversAfterFirstGrant() = with(Fixture()) {
        begin()
        session.authorizationChanged(IosTripAuthorization.NOT_DETERMINED)
        session.authorizationChanged(IosTripAuthorization.NOT_DETERMINED)
        session.deliver(sample)
        assertEquals(1, requests)
        assertEquals(0, starts)
        assertTrue(samples.isEmpty())
        session.authorizationChanged(IosTripAuthorization.WHEN_IN_USE)
        session.authorizationChanged(IosTripAuthorization.WHEN_IN_USE)
        session.authorizationChanged(IosTripAuthorization.ALWAYS)
        assertEquals(1, starts)
        assertTrue(session.isCollecting)
        session.deliver(sample)
        assertEquals(listOf(sample), samples)
    }

    @Test
    fun alreadyGrantedWhenInUseStartsWithoutRequestAndDuplicateStartDoesNotReplaceCallbacks() = with(Fixture()) {
        assertTrue(begin())
        session.authorizationChanged(IosTripAuthorization.WHEN_IN_USE)
        var duplicate = false
        assertFalse(session.begin({ duplicate = true }, { duplicate = true }))
        session.authorizationChanged(IosTripAuthorization.WHEN_IN_USE)
        session.deliver(sample)
        assertEquals(0, requests)
        assertEquals(1, starts)
        assertEquals(0, stops)
        assertEquals(listOf(sample), samples)
        assertFalse(duplicate)
    }

    @Test
    fun stopWhilePermissionPendingRejectsLateGrantAndSamples() = with(Fixture()) {
        begin()
        session.authorizationChanged(IosTripAuthorization.NOT_DETERMINED)
        session.stop()
        session.authorizationChanged(IosTripAuthorization.ALWAYS)
        session.deliver(sample)
        session.reportError(DeviceLocationError.PLATFORM_ERROR)
        assertEquals(1, stops)
        assertEquals(0, starts)
        assertFalse(session.isCollecting)
        assertTrue(samples.isEmpty())
        assertTrue(errors.isEmpty())
    }

    @Test
    fun denialEndsPendingSessionAndOnlyExplicitRetryCanStart() = with(Fixture()) {
        begin()
        session.authorizationChanged(IosTripAuthorization.NOT_DETERMINED)
        session.authorizationChanged(IosTripAuthorization.DENIED)
        session.authorizationChanged(IosTripAuthorization.ALWAYS)
        assertEquals(1, stops)
        assertEquals(0, starts)
        assertEquals(listOf(DeviceLocationError.IOS_LOCATION_ALWAYS_DENIED), errors)
        begin()
        session.authorizationChanged(IosTripAuthorization.ALWAYS)
        assertEquals(1, starts)
    }

    @Test
    fun downgradeToWhenInUseDoesNotInterruptExplicitSession() = with(Fixture()) {
        begin()
        session.authorizationChanged(IosTripAuthorization.ALWAYS)
        session.authorizationChanged(IosTripAuthorization.WHEN_IN_USE)
        session.authorizationChanged(IosTripAuthorization.ALWAYS)
        session.deliver(sample)
        assertEquals(1, starts)
        assertEquals(0, stops)
        assertEquals(0, requests)
        assertTrue(session.isCollecting)
        assertEquals(listOf(sample), samples)
        assertTrue(errors.isEmpty())
    }

    @Test
    fun revokedPermissionPreservesCaptureAndLateGrantsCannotRestart() {
        for (status in listOf(IosTripAuthorization.DENIED, IosTripAuthorization.RESTRICTED, IosTripAuthorization.NOT_DETERMINED)) {
            with(Fixture()) {
                begin()
                session.authorizationChanged(IosTripAuthorization.WHEN_IN_USE)
                session.deliver(sample)
                session.authorizationChanged(status)
                session.authorizationChanged(IosTripAuthorization.ALWAYS)
                session.deliver(sample)
                assertEquals(1, starts)
                assertEquals(1, stops)
                assertEquals(0, requests)
                assertFalse(session.isCollecting)
                assertEquals(listOf(sample), samples)
                assertEquals(listOf(DeviceLocationError.LOCATION_PERMISSION_REVOKED), errors)
            }
        }
    }

    @Test
    fun stopInvalidatesCallbacksBeforeNativeStopEvenIfReentrant() {
        var starts = 0
        var handled = false
        lateinit var session: IosTripRecordingSession
        session = IosTripRecordingSession({}, { starts++ }, {
            session.authorizationChanged(IosTripAuthorization.ALWAYS)
            session.reportError(DeviceLocationError.PLATFORM_ERROR)
        })
        session.begin({}, { handled = true })
        session.stop()
        assertEquals(0, starts)
        assertFalse(handled)
        assertFalse(session.isCollecting)
    }
}
