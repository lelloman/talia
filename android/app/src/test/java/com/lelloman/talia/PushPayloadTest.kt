package com.lelloman.talia

import org.junit.Assert.assertEquals
import org.junit.Test

class PushPayloadTest {
    private fun parse(json: String) = PushPayload.parse(json.toByteArray(Charsets.UTF_8))

    @Test fun reportOpensItsRunInReports() {
        val action = parse("""{"v":1,"type":"report.completed","event":"report:run-1","payload":{"run_id":"run-1","report_id":"daily","status":"completed","severity":"warning","title":"Daily report","summary":"One host needs attention"}}""")
        assertEquals(PushAction.Show("reports", "report:run-1", "Daily report", "One host needs attention", "reports", "run-1", "daily"), action)
    }

    @Test fun activeIncidentShowsOnTheIncidentsChannel() {
        val action = parse("""{"v":1,"type":"incident.state","payload":{"key":"host","active":true,"acknowledged":false,"title":"host","summary":"Host unavailable"}}""")
        assertEquals(PushAction.Show("incidents", "incident:host", "host", "Host unavailable", "overview", "", ""), action)
    }

    @Test fun resolvedOrAcknowledgedIncidentWithdrawsItsNotification() {
        assertEquals(PushAction.Cancel("incident:host"), parse("""{"type":"incident.state","payload":{"key":"host","active":0,"acknowledged":0}}"""))
        assertEquals(PushAction.Cancel("incident:host"), parse("""{"type":"incident.state","payload":{"key":"host","active":true,"acknowledged":true}}"""))
        assertEquals(PushAction.Cancel("incident:host"), parse("""{"type":"incident.state","payload":{"key":"host","active":1,"acknowledged":1}}"""))
    }

    @Test fun missingTitleFallsBackToTheAppName() {
        val action = parse("""{"type":"report.completed","payload":{"run_id":"r"}}""") as PushAction.Show
        assertEquals("Talìa", action.title)
    }

    @Test fun malformedOrUnknownPayloadsAreIgnored() {
        assertEquals(PushAction.Ignore, parse("not json"))
        assertEquals(PushAction.Ignore, parse("""{"type":"other","payload":{}}"""))
        assertEquals(PushAction.Ignore, parse("""{"type":"report.completed","payload":{}}"""))
        assertEquals(PushAction.Ignore, parse("""{"type":"incident.state"}"""))
    }
}
