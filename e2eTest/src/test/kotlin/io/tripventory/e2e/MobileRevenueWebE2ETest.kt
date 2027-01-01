package io.tripventory.e2e

import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.io.File

/** Production panel with a synthetic statement endpoint. OIDC and database are tested in the backend. */
class MobileRevenueWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `mobile revenue reconciles both programmes`() = withFailureArtifact {
        page.setViewportSize(390, 844)
        reconcile()
        captureEvidence("mobile-campaign-phone", stable = true)
        resetCampaign()
        captureEvidence("mobile-revenue-corrected-phone", stable = true)
    }

    @Test
    @Tag("smoke")
    fun `desktop revenue reconciles both programmes`() = withFailureArtifact {
        page.setViewportSize(1440, 1000)
        reconcile()
        captureEvidence("mobile-campaign-wide", stable = true)
        resetCampaign()
        captureEvidence("mobile-revenue-corrected-wide", stable = true)
    }

    private fun reconcile() {
        val root = "$webBaseUrl/api/v1/admin/reference"
        val panel = File("../backend/src/main/resources/admin/mobile.html").readText()
        var saved = false
        val report = listOf("AIRALO", "MOBIMATTER").joinToString(",", "[", "]") {
            """{"partner":"$it","currency":"PLN","pendingMinor":0,"approvedMinor":800,
                "reversedMinor":300,"paidMinor":800,"netMinor":500,"outstandingMinor":-300,
                "campaigns":[{"campaign":"WEB_TEST","netMinor":500}],"unattributedMinor":0}"""
        }
        page.onDialog { it.accept() }
        page.route("$root/**") { route ->
            val request = route.request()
            val path = request.url().removePrefix(root)
            if (path == "/mobile") {
                route.fulfill(Route.FulfillOptions().setContentType("text/html; charset=utf-8").setBody(panel))
            } else {
                val body = when (path) {
                    "/affiliate-revenue" -> if (saved) report else "[]"
                    "/affiliate-revenue/preview" -> report
                    "/affiliate-revenue/import" -> {
                        check(request.postData()?.contains(""""minor":"amount"""") == true)
                        saved = true
                        report
                    }
                    "/mobile-offers" -> """{"state":"DISABLED"}"""
                    else -> error("Unexpected panel request")
                }
                route.fulfill(Route.FulfillOptions().setContentType("application/json").setBody(body))
            }
        }
        page.navigate("$root/mobile")
        assertThat(page.locator("#ledger")).containsText("No statements")
        page.locator("#csv").fill("partner,transaction,item,revision,stage,amount,currency,campaign\n" +
            listOf("AIRALO", "MOBIMATTER").joinToString("\n") {
                "$it,SYNTH,TEST,1,APPROVED,800,PLN,WEB_TEST\n$it,SYNTH,TEST,2,PAID,800,PLN,\n$it,SYNTH,TEST,3,REVERSED,300,PLN,"
            })
        page.locator("#mapping summary").click()
        page.locator("#column-minor").fill("amount")
        page.locator("#preview").click()
        assertThat(page.locator("#commit")).isEnabled()
        page.locator("#column-minor").fill("other")
        assertThat(page.locator("#commit")).isDisabled()
        page.locator("#column-minor").fill("amount")
        page.locator("#mapping summary").click()
        page.locator("#preview").click()
        page.locator("#commit").click()
        val ledger = page.locator("#ledger")
        assertThat(ledger.locator("tr")).hasCount(3)
        assertThat(ledger).containsText("MOBIMATTER")
        assertThat(ledger).containsText("5.00")
        assertThat(ledger).containsText("WEB_TEST")
        assertThat(ledger).containsText("Unattributed")
        assertThat(ledger).containsText("-PLN")
        page.locator("#cohort summary").click()
        val rates = page.locator("#rates")
        assertThat(rates).containsText("eligible trips   —")
        for ((key, value) in mapOf("eligible" to "200", "impressions" to "100", "clicks" to "10",
            "orders" to "2", "unit" to "PLN", "approved" to "800", "reversed" to "300")) {
            page.locator("#figures [name=$key]").fill(value)
        }
        assertThat(rates).containsText("PLN 25.00")
        assertThat(rates).containsText("PLN 0.5000")
        assertThat(rates).containsText("10.00%")
        assertThat(rates).containsText("20.00%")
        page.locator("#figures select").selectOption("visits")
        assertThat(rates).containsText("eligible visits")
        rates.evaluate("e => { document.activeElement.blur(); e.scrollIntoView({block:'end'}) }")
        check(rates.evaluate("e => e.getBoundingClientRect().top >= 0 && e.getBoundingClientRect().bottom <= innerHeight + 1") == true)
        check(page.locator("#figures").evaluate("e => e.scrollWidth <= e.clientWidth") == true)
    }

    private fun resetCampaign() {
        val rates = page.locator("#rates")
        val ledger = page.locator("#ledger")
        page.locator("#figures [name=eligible]").fill("2000")
        page.locator("#figures [name=approved]").fill("835")
        assertThat(rates).containsText("PLN 2.68")
        page.locator("#figures button").click()
        assertThat(rates).containsText("eligible trips   —")
        page.locator("#cohort summary").click()
        page.evaluate("window.scrollTo(0,0)")
        check(ledger.evaluate("e => e.scrollWidth <= e.clientWidth") == true)
    }
}
