package io.tripventory.compose

@Volatile private var developmentApiBaseUrl: String? = null

/** Debug builds may name another development backend; blank keeps the address an emulator uses for its computer. */
fun initializeDevelopmentApiBaseUrl(url: String) {
    developmentApiBaseUrl = url.trim().trimEnd('/').takeIf { it.isNotEmpty() }
}

actual fun platformApiBaseUrl(): String = developmentApiBaseUrl ?: "http://10.0.2.2:8081"
