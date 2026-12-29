package io.tripventory.identity.demo

import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.MediaType
import org.springframework.http.ResponseCookie
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping(DemoSessions.BASE)
class DemoBrowserController(private val sessions: DemoSessions) {
    @GetMapping
    fun status(request: HttpServletRequest): Map<String, Any?> {
        val session = sessions.resolve(request.demoCookie())
        return mapOf(
            "enabled" to sessions.available(),
            "accountId" to session?.userId?.toString(),
            "sessionBinding" to session?.browserBinding?.toString(),
            "importEnabled" to (session != null && sessions.importEnabled),
        )
    }

    @PostMapping(consumes = [MediaType.TEXT_PLAIN_VALUE])
    fun exchange(req: HttpServletRequest, res: HttpServletResponse) {
        // A bounded stream avoids buffering oversized credentials or including input in parse errors.
        val bytes = req.inputStream.readNBytes(129)
        val code = if (bytes.size <= 128) runCatching { bytes.decodeToString(throwOnInvalidSequence = true) }.getOrNull() else null
        val token = code?.let(sessions::exchange)
        if (token == null) {
            res.status = 401
            return
        }
        sessions.revoke(req.demoCookie())
        cookie(res, token, DemoSessions.MAX_AGE)
        res.status = 204
    }

    @PostMapping("/logout")
    fun logout(req: HttpServletRequest, res: HttpServletResponse) {
        val session = sessions.resolve(req.demoCookie())
        // A stale tab cannot clear or revoke a replacement cookie from another login.
        if (session != null && req.singleHeader("X-Tripventory-Demo-Binding") != session.browserBinding.toString()) {
            res.status = 409
            return
        }
        sessions.revoke(req.demoCookie())
        cookie(res, "", 0)
        res.status = 204
    }

    private fun cookie(response: HttpServletResponse, value: String, seconds: Long) {
        val cookie = ResponseCookie.from(DemoSessions.COOKIE, value)
            .secure(true).httpOnly(true).sameSite("Strict").path("/").maxAge(seconds).build()
        response.addHeader("Set-Cookie", cookie.toString())
    }
}
