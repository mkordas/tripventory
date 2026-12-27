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
    fun status(request: HttpServletRequest): Map<String, Any?> = mapOf(
        "enabled" to sessions.available(),
        "accountId" to sessions.resolve(request.demoCookie())?.toString(),
    )

    @PostMapping(consumes = [MediaType.TEXT_PLAIN_VALUE])
    fun exchange(req: HttpServletRequest, res: HttpServletResponse) {
        // A bounded stream avoids buffering oversized credentials or including input in parse errors.
        val bytes = req.inputStream.readNBytes(129)
        val token = if (bytes.size <= 128) sessions.exchange(bytes.decodeToString()) else null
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
