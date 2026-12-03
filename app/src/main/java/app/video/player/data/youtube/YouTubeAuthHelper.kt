/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package app.video.player.data.youtube

import android.webkit.CookieManager
import java.security.MessageDigest
import java.util.Locale

/**
 * Isolated helper for Chromium WebView YouTube cookies and InnerTube SAPISIDHASH authorization.
 * Shares cookies automatically with HorizonPlayer's [app.video.player.network.AndroidCookieJar]
 * when users verify or sign in via the in-tab WebView dialog.
 */
object YouTubeAuthHelper {
  private const val YT_ORIGIN = "https://www.youtube.com"
  private const val YT_MOBILE_URL = "https://m.youtube.com"

  private fun cookieManagerOrNull(): CookieManager? =
    try {
      CookieManager.getInstance()
    } catch (_: Throwable) {
      null
    }

  fun readCookiesMap(): Map<String, String> {
    val cm = cookieManagerOrNull() ?: return emptyMap()
    val raw =
      listOfNotNull(
        cm.getCookie(YT_ORIGIN),
        cm.getCookie(YT_MOBILE_URL),
      ).filter { it.isNotBlank() }
        .joinToString("; ")
    if (raw.isBlank()) return emptyMap()
    val result = linkedMapOf<String, String>()
    raw.split(';').forEach { part ->
      val idx = part.indexOf('=')
      if (idx > 0) {
        val name = part.substring(0, idx).trim()
        val value = part.substring(idx + 1).trim()
        if (name.isNotEmpty() && value.isNotEmpty()) {
          result[name] = value
        }
      }
    }
    return result
  }

  fun cookieHeaderString(): String? =
    readCookiesMap()
      .entries
      .takeIf { it.isNotEmpty() }
      ?.joinToString("; ") { "${it.key}=${it.value}" }

  fun hasAuthenticatedSession(): Boolean {
    val cookies = readCookiesMap()
    return !cookies["SAPISID"].isNullOrBlank() ||
      !cookies["__Secure-3PAPISID"].isNullOrBlank() ||
      !cookies["__Secure-1PAPISID"].isNullOrBlank()
  }

  /**
   * Builds the standard `SAPISIDHASH <ts>_<sha1>` authorization header required by InnerTube
   * when sending authenticated WebView cookies (`WEB`, `MWEB`, `TVHTML5`).
   */
  fun buildSapIsidAuthHeader(origin: String = YT_ORIGIN): String? {
    val cookies = readCookiesMap()
    val sapisid =
      cookies["__Secure-3PAPISID"]
        ?: cookies["SAPISID"]
        ?: cookies["__Secure-1PAPISID"]
        ?: return null
    val timestamp = System.currentTimeMillis() / 1000L
    val digest =
      MessageDigest
        .getInstance("SHA-1")
        .digest("$timestamp $sapisid $origin".toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(Locale.ROOT, it) }
    return "SAPISIDHASH ${timestamp}_$digest"
  }

  fun flushCookies() {
    runCatching { cookieManagerOrNull()?.flush() }
  }

  fun clearYouTubeCookies() {
    val cm = cookieManagerOrNull() ?: return
    runCatching {
      val domains =
        listOf(
          "https://www.youtube.com" to ".youtube.com",
          "https://m.youtube.com" to ".youtube.com",
          "https://accounts.google.com" to ".google.com",
        )
      domains.forEach { (url, domain) ->
        val raw = cm.getCookie(url).orEmpty()
        raw.split(';').forEach { entry ->
          val name = entry.substringBefore('=').trim()
          if (name.isNotEmpty()) {
            cm.setCookie(url, "$name=; Max-Age=0; path=/; domain=$domain")
            cm.setCookie(url, "$name=; Max-Age=0; path=/")
          }
        }
      }
      cm.flush()
    }
  }
}
