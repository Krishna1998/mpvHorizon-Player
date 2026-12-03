/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package app.video.player.data.youtube

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import app.video.player.network.awaitResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.CompletableFuture
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Self-contained Android WebView BotGuard PoToken minter.
 * Executes YouTube's `/youtubei/v1/att/get` BotGuard interpreter inside a sandboxed WebView
 * (`blockNetworkLoads = true`), exchanges the snapshot with `/api/jnn/v1/GenerateIT`, and mints
 * short-lived URL-safe base64 PoTokens for InnerTube `/player` requests.
 */
class YouTubeBotGuardHelper(
  private val context: Context?,
  private val okHttpClient: OkHttpClient,
) {
  companion object {
    private const val TAG = "YouTubeBotGuardHelper"
    private const val JS_BRIDGE = "HorizonPoTokenBridge"
    private const val REQUEST_KEY = "O43z0dpjhgX20SCx4KAo"
    private const val GOOGLE_API_KEY = "AIzaSyDyT5W0Jh49F30Pqqtyfdf7pDLFKLJoAnw"
    private const val WEB_UA =
      "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private const val CACHE_TTL_MS = 15 * 60_000L
    private val TRUSTED_HOSTS = setOf("www.google.com", "www.gstatic.com")

    private val BOOTSTRAP_HTML =
      """
      <!DOCTYPE html>
      <html lang="en"><head><title></title><script>
          var bgVmFunctions = null;
          var poTokenMinter = null;

          function loadBotGuard(challengeData) {
            var bgVm = window[challengeData.globalName];
            bgVmFunctions = null;
            if (!bgVm || !bgVm.a) throw new Error("BotGuard VM unavailable");

            var vmLoad = bgVm.a(challengeData.program, function(asyncSnapshotFunction, shutdownFunction, passEventFunction, checkCameraFunction) {
              bgVmFunctions = {
                asyncSnapshotFunction: asyncSnapshotFunction,
                shutdownFunction: shutdownFunction,
                passEventFunction: passEventFunction,
                checkCameraFunction: checkCameraFunction
              };
            }, true, undefined, function() {}, [[], []], undefined, false,
                [function() {}, function() {}, function() {}, function() {}, function() {}]);

            return Promise.resolve(vmLoad).then(function() {
              return new Promise(function(resolve, reject) {
                var attempts = 0;
                var interval = setInterval(function() {
                  if (bgVmFunctions && bgVmFunctions.asyncSnapshotFunction) {
                    clearInterval(interval);
                    resolve(bgVmFunctions);
                  } else if (++attempts >= 8000) {
                    clearInterval(interval);
                    reject(new Error("Timed out waiting for BotGuard VM"));
                  }
                }, 1);
              });
            });
          }

          function snapshot(vmFunctions, webPoSignalOutput) {
            return new Promise(function(resolve, reject) {
              try {
                vmFunctions.asyncSnapshotFunction(function(response) { resolve(response); }, [
                  undefined,
                  undefined,
                  webPoSignalOutput,
                  undefined
                ]);
              } catch (error) {
                reject(error);
              }
            });
          }

          function runHorizonBotGuard(challengeData) {
            var interpreter = challengeData.interpreterJavascript.privateDoNotAccessOrElseSafeScriptWrappedValue;
            if (!interpreter) throw new Error("BotGuard interpreter empty");
            new Function(interpreter)();
            var webPoSignalOutput = [];
            return loadBotGuard({
              globalName: challengeData.globalName,
              program: challengeData.program
            }).then(function(vmFunctions) {
              return snapshot(vmFunctions, webPoSignalOutput);
            }).then(function(botguardResponse) {
              globalThis.__horizonWebPoSignalOutput = webPoSignalOutput;
              $JS_BRIDGE.onBotGuardReady(botguardResponse);
            }).catch(function(err) {
              $JS_BRIDGE.onError(String(err));
            });
          }

          async function mintHorizonPoToken(integrityBytes, identifierBytes) {
            try {
              var signalOut = globalThis.__horizonWebPoSignalOutput;
              var getMinter = signalOut && signalOut[0];
              if (typeof getMinter !== "function") {
                throw new Error("BotGuard minter factory unavailable");
              }
              var minter = await getMinter(integrityBytes);
              if (typeof minter !== "function") {
                throw new Error("BotGuard minter unavailable");
              }
              var tokenBytes = await minter(identifierBytes);
              if (!(tokenBytes instanceof Uint8Array)) {
                throw new Error("Invalid PoToken bytes");
              }
              $JS_BRIDGE.onTokenReady(Array.from(tokenBytes).join(","));
            } catch (err) {
              $JS_BRIDGE.onError(String(err));
            }
          }
      </script></head><body></body></html>
      """.trimIndent()
  }

  private val json = Json { ignoreUnknownKeys = true; isLenient = true }
  private val mutex = Mutex()

  @Volatile private var cachedToken: String? = null
  @Volatile private var cachedIdentifier: String? = null
  @Volatile private var cachedAtMs: Long = 0L

  fun invalidate() {
    cachedToken = null
    cachedIdentifier = null
    cachedAtMs = 0L
  }

  suspend fun getOrMintPoToken(identifier: String): String? {
    val appContext = context?.applicationContext ?: return null
    val now = System.currentTimeMillis()
    val existing = cachedToken
    if (!existing.isNullOrBlank() && cachedIdentifier == identifier && (now - cachedAtMs) < CACHE_TTL_MS) {
      return existing
    }

    return mutex.withLock {
      val recheckNow = System.currentTimeMillis()
      val recheckExisting = cachedToken
      if (!recheckExisting.isNullOrBlank() && cachedIdentifier == identifier && (recheckNow - cachedAtMs) < CACHE_TTL_MS) {
        return@withLock recheckExisting
      }
      val minted =
        try {
          withTimeout(12_000L) {
            mintInternal(appContext, identifier)
          }
        } catch (cancel: CancellationException) {
          throw cancel
        } catch (e: Throwable) {
          Log.w(TAG, "BotGuard PoToken minting failed: ${e.message}")
          null
        }
      if (!minted.isNullOrBlank()) {
        cachedToken = minted
        cachedIdentifier = identifier
        cachedAtMs = System.currentTimeMillis()
      }
      minted
    }
  }

  private suspend fun mintInternal(
    appContext: Context,
    identifier: String,
  ): String? {
    // 1. Request BotGuard challenge from InnerTube /att/get
    val attReqJson =
      """{"context":{"client":{"clientName":"WEB","clientVersion":"2.20250312.04.00","hl":"en","gl":"US"}},"engagementType":"ENGAGEMENT_TYPE_UNBOUND"}"""
    val attReqBuilder =
      Request
        .Builder()
        .url("https://www.youtube.com/youtubei/v1/att/get?prettyPrint=false")
        .header("User-Agent", WEB_UA)
        .header("Content-Type", "application/json")
        .header("Origin", "https://www.youtube.com")
    YouTubeAuthHelper.buildSapIsidAuthHeader()?.let { auth ->
      attReqBuilder.header("Authorization", auth)
      attReqBuilder.header("X-Origin", "https://www.youtube.com")
      attReqBuilder.header("X-Goog-AuthUser", "0")
    }
    YouTubeAuthHelper.cookieHeaderString()?.let { cookie ->
      attReqBuilder.header("Cookie", cookie)
    }

    val attBody =
      withContext(Dispatchers.IO) {
        okHttpClient.newCall(attReqBuilder.post(attReqJson.toRequestBody("application/json".toMediaType())).build()).awaitResponse().use { resp ->
          if (!resp.isSuccessful) return@use null
          resp.body.string()
        }
      } ?: return null

    val attRoot = runCatching { json.parseToJsonElement(attBody).jsonObject }.getOrNull() ?: return null
    val bgChallenge = attRoot["bgChallenge"]?.jsonObject ?: return null
    val rawInterpUrl =
      bgChallenge["interpreterUrl"]
        ?.jsonObject
        ?.get("privateDoNotAccessOrElseTrustedResourceUrlWrappedValue")
        ?.jsonPrimitive
        ?.contentOrNull
        ?: return null
    val normalizedInterpUrl = if (rawInterpUrl.startsWith("//")) "https:$rawInterpUrl" else rawInterpUrl
    val parsedUri = runCatching { Uri.parse(normalizedInterpUrl) }.getOrNull() ?: return null
    if (parsedUri.scheme != "https" || parsedUri.host !in TRUSTED_HOSTS) {
      return null
    }

    val interpreterJs =
      withContext(Dispatchers.IO) {
        val req = Request.Builder().url(normalizedInterpUrl).header("User-Agent", WEB_UA).get().build()
        okHttpClient.newCall(req).awaitResponse().use { resp ->
          if (!resp.isSuccessful) null else resp.body.string()
        }
      } ?: return null

    val challengePayload =
      JsonObject(
        mapOf(
          "interpreterJavascript" to
            JsonObject(
              mapOf(
                "privateDoNotAccessOrElseSafeScriptWrappedValue" to JsonPrimitive(interpreterJs),
                "privateDoNotAccessOrElseTrustedResourceUrlWrappedValue" to JsonPrimitive(normalizedInterpUrl),
              ),
            ),
          "interpreterHash" to (bgChallenge["interpreterHash"] ?: return null),
          "program" to (bgChallenge["program"] ?: return null),
          "globalName" to (bgChallenge["globalName"] ?: return null),
        ),
      )
    val challengeJsonString = json.encodeToString(JsonObject.serializer(), challengePayload)

    // 2. Run BotGuard VM inside a sandboxed WebView on Main thread
    var webView: WebView? = null
    try {
      val bridge = Bridge()
      val activeWebView = createAndLoadWebView(appContext, bridge)
      webView = activeWebView

      val botguardResponse =
        withContext(Dispatchers.Main) {
          bridge.awaitBotGuard(activeWebView, challengeJsonString)
        }

      // 3. Exchange BotGuard snapshot with GenerateIT for the integrity token
      val jnnBody = """["$REQUEST_KEY",${json.encodeToString(JsonPrimitive.serializer(), JsonPrimitive(botguardResponse))}]"""
      val jnnReq =
        Request
          .Builder()
          .url("https://www.youtube.com/api/jnn/v1/GenerateIT")
          .header("User-Agent", WEB_UA)
          .header("Accept", "application/json")
          .header("Content-Type", "application/json+protobuf")
          .header("x-goog-api-key", GOOGLE_API_KEY)
          .header("x-user-agent", "grpc-web-javascript/0.1")
          .post(jnnBody.toRequestBody("application/json+protobuf".toMediaType()))
          .build()

      val jnnResp =
        withContext(Dispatchers.IO) {
          okHttpClient.newCall(jnnReq).awaitResponse().use { resp ->
            if (!resp.isSuccessful) null else resp.body.string()
          }
        } ?: return null

      val integrityArray = runCatching { json.parseToJsonElement(jnnResp).jsonArray }.getOrNull() ?: return null
      val integrityB64 = integrityArray.firstOrNull()?.jsonPrimitive?.contentOrNull ?: return null
      val integrityU8Expr = base64ToUint8ArrayExpr(integrityB64) ?: return null
      val idU8Expr = bytesToUint8ArrayExpr(identifier.encodeToByteArray())

      return withContext(Dispatchers.Main) {
        bridge.awaitToken(activeWebView, integrityU8Expr, idU8Expr)
      }
    } finally {
      val toDestroy = webView
      if (toDestroy != null) {
        val cleanup = Runnable {
          runCatching {
            toDestroy.loadUrl("about:blank")
            toDestroy.removeJavascriptInterface(JS_BRIDGE)
            toDestroy.removeAllViews()
            toDestroy.destroy()
          }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
          cleanup.run()
        } else {
          Handler(Looper.getMainLooper()).post(cleanup)
        }
      }
    }
  }

  @SuppressLint("SetJavaScriptEnabled")
  private suspend fun createAndLoadWebView(
    appContext: Context,
    bridge: Bridge,
  ): WebView =
    withContext(Dispatchers.Main) {
      val view = WebView(appContext)
      view.settings.apply {
        javaScriptEnabled = true
        userAgentString = WEB_UA
        blockNetworkLoads = true
        allowFileAccess = false
        allowContentAccess = false
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        javaScriptCanOpenWindowsAutomatically = false
        setSupportMultipleWindows(false)
      }
      runCatching { CookieManager.getInstance().setAcceptCookie(true) }
      view.webChromeClient = WebChromeClient()
      view.addJavascriptInterface(bridge, JS_BRIDGE)
      val htmlWithSignal = BOOTSTRAP_HTML.replace("</script>", "\n$JS_BRIDGE.onPageBootstrapped();</script>")
      bridge.awaitBootstrap(view, htmlWithSignal)
      view
    }

  private fun base64ToUint8ArrayExpr(base64: String): String? =
    runCatching {
      val normalized = base64.replace('+', '-').replace('/', '_').replace(".", "=")
      val padded = normalized + "=".repeat((4 - normalized.length % 4) % 4)
      val bytes = Base64.decode(padded, Base64.URL_SAFE)
      bytesToUint8ArrayExpr(bytes)
    }.getOrNull()

  private fun bytesToUint8ArrayExpr(bytes: ByteArray): String =
    "new Uint8Array([${bytes.joinToString(",") { (it.toInt() and 0xFF).toString() }}])"

  private fun u8ListToUrlSafeBase64(csv: String): String {
    val parts = csv.split(',')
    val bytes = ByteArray(parts.size)
    parts.forEachIndexed { idx, s ->
      val b = s.trim().toInt()
      bytes[idx] = b.toByte()
    }
    return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP)
  }

  private inner class Bridge {
    @Volatile var bootstrapFuture: CompletableFuture<Unit>? = null
    @Volatile var botGuardFuture: CompletableFuture<String>? = null
    @Volatile var tokenFuture: CompletableFuture<String>? = null

    suspend fun awaitBootstrap(
      webView: WebView,
      html: String,
    ) {
      val future = CompletableFuture<Unit>()
      bootstrapFuture = future
      webView.loadDataWithBaseURL("https://www.youtube.com", html, "text/html", "utf-8", null)
      awaitFuture(future)
    }

    suspend fun awaitBotGuard(
      webView: WebView,
      challengeJson: String,
    ): String {
      val future = CompletableFuture<String>()
      botGuardFuture = future
      webView.evaluateJavascript("try { runHorizonBotGuard($challengeJson); } catch(e) { $JS_BRIDGE.onError(String(e)); }", null)
      return awaitFuture(future)
    }

    suspend fun awaitToken(
      webView: WebView,
      integrityU8Expr: String,
      idU8Expr: String,
    ): String {
      val future = CompletableFuture<String>()
      tokenFuture = future
      webView.evaluateJavascript("try { mintHorizonPoToken($integrityU8Expr, $idU8Expr); } catch(e) { $JS_BRIDGE.onError(String(e)); }", null)
      val csv = awaitFuture(future)
      return u8ListToUrlSafeBase64(csv)
    }

    @JavascriptInterface
    fun onPageBootstrapped() {
      bootstrapFuture?.complete(Unit)
    }

    @JavascriptInterface
    fun onBotGuardReady(response: String) {
      botGuardFuture?.complete(response)
    }

    @JavascriptInterface
    fun onTokenReady(csvBytes: String) {
      tokenFuture?.complete(csvBytes)
    }

    @JavascriptInterface
    fun onError(error: String) {
      val ex = IllegalStateException(error)
      bootstrapFuture?.completeExceptionally(ex)
      botGuardFuture?.completeExceptionally(ex)
      tokenFuture?.completeExceptionally(ex)
    }
  }

  private suspend fun <T> awaitFuture(future: CompletableFuture<T>): T =
    suspendCancellableCoroutine { cont ->
      future.whenComplete { value, error ->
        if (!cont.isActive) return@whenComplete
        if (error != null) {
          cont.resumeWithException(error.cause ?: error)
        } else {
          cont.resume(value)
        }
      }
      cont.invokeOnCancellation { future.cancel(true) }
    }
}
