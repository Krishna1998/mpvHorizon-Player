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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Isolated helper for Chromium WebView YouTube cookies and InnerTube SAPISIDHASH authorization.
 * Shares cookies automatically with HorizonPlayer's [app.video.player.network.AndroidCookieJar]
 * when users verify or sign in via the in-tab WebView dialog.
 */
object YouTubeAuthHelper {
  private const val YT_ORIGIN = "https://www.youtube.com"
  private const val YT_MOBILE_URL = "https://m.youtube.com"
  const val YT_MUSIC_ORIGIN = "https://music.youtube.com"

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
        cm.getCookie(YT_MUSIC_ORIGIN),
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

  private val CORE_AUTH_COOKIE_NAMES =
    listOf(
      "SAPISID",
      "APISID",
      "HSID",
      "SSID",
      "SID",
      "SIDCC",
      "LSID",
      "LOGIN_INFO",
      "__Secure-3PAPISID",
      "__Secure-1PAPISID",
      "__Secure-3PSID",
      "__Secure-1PSID",
      "__Secure-3PSIDCC",
      "__Secure-1PSIDCC",
      "__Secure-3PSIDTS",
      "__Secure-1PSIDTS",
      "__Host-3PLSID",
      "__Host-1PLSID",
    )

  private val CLEAR_DOMAIN_PAIRS =
    listOf(
      "https://www.youtube.com" to ".youtube.com",
      "https://m.youtube.com" to ".youtube.com",
      "https://music.youtube.com" to ".youtube.com",
      "https://youtube.com" to ".youtube.com",
      "https://studio.youtube.com" to ".youtube.com",
      "https://accounts.google.com" to ".google.com",
      "https://google.com" to ".google.com",
      "https://www.google.com" to ".google.com",
      "https://youtubei.googleapis.com" to ".googleapis.com",
    )

  fun clearYouTubeCookies() {
    val cm = cookieManagerOrNull() ?: return
    runCatching {
      buildCookieDeletionOps(cm).forEach { (url, header) ->
        cm.setCookie(url, header)
      }
      cm.removeSessionCookies(null)
      cm.flush()
    }
  }

  suspend fun clearYouTubeCookiesAsync() {
    val cm = cookieManagerOrNull() ?: return
    withContext(Dispatchers.Main) {
      runCatching {
        buildCookieDeletionOps(cm).forEach { (url, header) ->
          cm.setCookie(url, header)
        }
        // Chromium CookieManager processes cookie mutations FIFO on its cookie thread;
        // awaiting removeSessionCookies drains all preceding setCookie calls cleanly.
        suspendCancellableCoroutine { cont ->
          cm.removeSessionCookies {
            if (cont.isActive) cont.resume(Unit)
          }
        }
        cm.flush()

        // WebView 130+ / CHIPS partitioned __Secure-* cookies can ignore domain expirations;
        // if any YouTube auth cookie still persists after targeted removal, clear CookieManager.
        if (hasAuthenticatedSession()) {
          suspendCancellableCoroutine { cont ->
            cm.removeAllCookies {
              if (cont.isActive) cont.resume(Unit)
            }
          }
          cm.flush()
        }
      }
    }
  }

  private fun buildCookieDeletionOps(cm: CookieManager): List<Pair<String, String>> {
    val ops = mutableListOf<Pair<String, String>>()
    val discoveredNames = linkedSetOf<String>().apply { addAll(CORE_AUTH_COOKIE_NAMES) }
    CLEAR_DOMAIN_PAIRS.forEach { (url, _) ->
      cm.getCookie(url).orEmpty().split(';').forEach { entry ->
        val name = entry.substringBefore('=').trim()
        if (name.isNotEmpty()) discoveredNames += name
      }
    }
    val epoch = "Expires=Thu, 01 Jan 1970 00:00:00 GMT; Max-Age=0; Path=/"
    CLEAR_DOMAIN_PAIRS.forEach { (url, domain) ->
      discoveredNames.forEach { name ->
        val hostOnlyHeaders =
          if (name.startsWith("__Host-") || name.startsWith("__Secure-")) {
            listOf(
              "$name=; $epoch; Secure; SameSite=None",
              "$name=; $epoch; Secure",
            )
          } else {
            listOf(
              "$name=; $epoch; Secure; SameSite=None",
              "$name=; $epoch",
            )
          }
        hostOnlyHeaders.forEach { header -> ops += url to header }
        if (!name.startsWith("__Host-")) {
          val domainHeaders =
            if (name.startsWith("__Secure-")) {
              listOf(
                "$name=; $epoch; Domain=$domain; Secure; SameSite=None",
                "$name=; $epoch; Domain=$domain; Secure",
              )
            } else {
              listOf(
                "$name=; $epoch; Domain=$domain; Secure; SameSite=None",
                "$name=; $epoch; Domain=$domain",
              )
            }
          domainHeaders.forEach { header -> ops += url to header }
        }
      }
    }
    return ops
  }
}
