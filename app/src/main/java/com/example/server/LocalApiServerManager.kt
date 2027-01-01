package com.example.server

import android.content.Context
import android.os.PowerManager
import com.example.engine.LiteRtLmRunner
import com.example.model.LocalServerConfig
import com.example.model.LocalServerState
import com.example.model.ModelImportState
import com.example.model.ServerLogEntry
import com.example.model.TuningConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max

class LocalApiServerManager(
    private val context: Context,
    private val runner: LiteRtLmRunner,
    private val modelState: StateFlow<ModelImportState>,
    private val tuningConfig: StateFlow<TuningConfig>,
    private val serverConfig: StateFlow<LocalServerConfig>,
    private val serverState: MutableStateFlow<LocalServerState>
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lifecycleMutex = Mutex()
    private val activeRequestCount = AtomicInteger(0)
    private val totalRequestCount = AtomicInteger(0)
    private val logIdSeq = AtomicLong(1L)

    @Volatile
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    suspend fun start() = lifecycleMutex.withLock {
        if (serverSocket != null && serverSocket?.isClosed == false) {
            refreshNetworkUrls(serverConfig.value.port)
            return@withLock
        }

        val cfg = serverConfig.value
        val port = cfg.port.coerceIn(1024, 65535)
        serverState.update {
            it.copy(
                isStarting = true,
                lastError = null,
                activePort = port,
                loopbackBaseUrl = "http://127.0.0.1:$port"
            )
        }

        try {
            val socket = ServerSocket().apply {
                reuseAddress = true
                bind(java.net.InetSocketAddress(InetAddress.getByName(cfg.bindMode.host), port), 32)
            }
            serverSocket = socket
            acquireWakeLock()

            val lanIp = resolveDeviceLanIpv4()
            val lanUrl = if (cfg.bindMode.host == "0.0.0.0" && lanIp != null) "http://$lanIp:$port" else null

            serverState.update {
                it.copy(
                    isRunning = true,
                    isStarting = false,
                    activePort = port,
                    loopbackBaseUrl = "http://127.0.0.1:$port",
                    lanBaseUrl = lanUrl,
                    isEngineWarm = runner.isEngineWarm(),
                    lastError = null
                )
            }
            appendLog("SYS", "BIND ${cfg.bindMode.host}:$port", 200, "llama.cpp spoof=${cfg.spoofLlamaCpp}")

            acceptJob = scope.launch {
                while (isActive) {
                    val client = try {
                        socket.accept()
                    } catch (_: SocketException) {
                        break
                    } catch (e: IOException) {
                        if (!socket.isClosed) {
                            appendLog("SYS", "ACCEPT", 500, e.message ?: "Accept error")
                        }
                        break
                    }
                    launch {
                        handleClientSocket(client)
                    }
                }
            }
        } catch (e: Exception) {
            runCatching { serverSocket?.close() }
            serverSocket = null
            releaseWakeLock()
            serverState.update {
                it.copy(
                    isRunning = false,
                    isStarting = false,
                    lastError = e.localizedMessage ?: "Failed to bind port $port"
                )
            }
            throw e
        }
    }

    suspend fun stop() = lifecycleMutex.withLock {
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        releaseWakeLock()
        activeRequestCount.set(0)
        serverState.update {
            it.copy(
                isRunning = false,
                isStarting = false,
                activeRequests = 0,
                isEngineWarm = runner.isEngineWarm()
            )
        }
        appendLog("SYS", "STOP", 200, "Server stopped")
    }

    fun clearLogs() {
        serverState.update { it.copy(logs = emptyList()) }
    }

    fun refreshNetworkUrls(port: Int = serverConfig.value.port) {
        val cfg = serverConfig.value
        val lanIp = resolveDeviceLanIpv4()
        val lanUrl = if (cfg.bindMode.host == "0.0.0.0" && lanIp != null) "http://$lanIp:$port" else null
        serverState.update {
            it.copy(
                activePort = port,
                loopbackBaseUrl = "http://127.0.0.1:$port",
                lanBaseUrl = lanUrl,
                isEngineWarm = runner.isEngineWarm()
            )
        }
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = context.getSystemService(PowerManager::class.java)
        wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "EdgeTuneG4:LocalApiServer")?.apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
        wakeLock = null
    }

    private data class HttpRequest(
        val method: String,
        val rawPath: String,
        val path: String,
        val headers: Map<String, String>,
        val body: String
    )

    private suspend fun handleClientSocket(socket: Socket) {
        socket.use { client ->
            try {
                client.tcpNoDelay = true
                client.soTimeout = 15_000
                val input = BufferedInputStream(client.getInputStream(), 16 * 1024)
                val output = client.getOutputStream()

                val req = readHttpRequest(input) ?: return
                client.soTimeout = 0 // Allow long prefill / generation once parsed

                val cfg = serverConfig.value
                if (req.method == "OPTIONS") {
                    writeJsonResponse(output, 204, null, cfg)
                    return
                }

                if (!isAuthorized(req.headers, cfg)) {
                    val err = openAiErrorJson("Invalid API key provided.", "authentication_error", 401)
                    writeJsonResponse(output, 401, err, cfg)
                    appendLog(req.method, req.path, 401, "Unauthorized")
                    return
                }

                dispatchRequest(req, output, cfg)
            } catch (_: CancellationException) {
                // Normal shutdown
            } catch (e: IOException) {
                // Client disconnected or network reset
                val msg = e.message ?: "Socket I/O"
                if (!msg.contains("Broken pipe", ignoreCase = true) &&
                    !msg.contains("Connection reset", ignoreCase = true)
                ) {
                    appendLog("ERR", "SOCKET", 500, msg)
                }
            } catch (e: Exception) {
                runCatching {
                    val err = openAiErrorJson(e.message ?: "Internal server error", "server_error", 500)
                    writeJsonResponse(client.getOutputStream(), 500, err, serverConfig.value)
                }
                appendLog("ERR", "HTTP", 500, e.message ?: "Error")
            }
        }
    }

    private suspend fun dispatchRequest(
        req: HttpRequest,
        output: OutputStream,
        cfg: LocalServerConfig
    ) {
        val normPath = normalizePath(req.path)

        when {
            req.method == "GET" && normPath == "/" -> {
                val ready = modelState.value as? ModelImportState.Ready
                val json = JSONObject().apply {
                    put("status", if (ready != null) "ok" else "no_model")
                    put("server", if (cfg.spoofLlamaCpp) "llama.cpp" else "Agnite RT")
                    put("spoof_llama_cpp", cfg.spoofLlamaCpp)
                    put("backend", cfg.backendMode.shortLabel)
                    put("model_id", resolveAdvertisedModelId(cfg, ready))
                    put("model_loaded", ready != null)
                    put("engine_warm", runner.isEngineWarm())
                    put("endpoints", JSONArray(listOf(
                        "/health", "/props", "/slots", "/tokenize",
                        "/v1/models", "/v1/chat/completions", "/v1/completions", "/completion"
                    )))
                }.toString()
                writeJsonResponse(output, 200, json, cfg)
                appendLog(req.method, req.rawPath, 200, "Root status")
            }

            req.method == "GET" && normPath == "/health" -> {
                val ready = modelState.value as? ModelImportState.Ready
                if (ready != null) {
                    writeJsonResponse(output, 200, JSONObject().put("status", "ok").toString(), cfg)
                    appendLog(req.method, req.rawPath, 200, "ok")
                } else {
                    val err = JSONObject().put(
                        "error",
                        JSONObject().apply {
                            put("message", "No .litertlm model imported in Agnite RT yet")
                            put("type", "unavailable_error")
                            put("code", 503)
                        }
                    ).toString()
                    writeJsonResponse(output, 503, err, cfg)
                    appendLog(req.method, req.rawPath, 503, "Model not loaded")
                }
            }

            req.method == "GET" && normPath == "/props" -> {
                val ready = modelState.value as? ModelImportState.Ready
                val modelId = resolveAdvertisedModelId(cfg, ready)
                val tCfg = tuningConfig.value
                val json = JSONObject().apply {
                    put("default_generation_settings", buildGenerationSettingsJson(tCfg, modelId))
                    put("total_slots", 1)
                    put("model_alias", modelId)
                    put("model_path", ready?.fileName ?: modelId)
                    put("modalities", JSONObject().put("vision", false).put("audio", false))
                    put("endpoint_slots", true)
                    put("endpoint_metrics", false)
                    put("build_info", if (cfg.spoofLlamaCpp) "b4890-edgetuneg4" else "EdgeTuneG4-0.21.0")
                    put("chat_template", "{% for message in messages %}{{ message['role'] + ': ' + message['content'] + '\n' }}{% endfor %}")
                }.toString()
                writeJsonResponse(output, 200, json, cfg)
                appendLog(req.method, req.rawPath, 200, "llama.cpp props")
            }

            req.method == "GET" && normPath == "/slots" -> {
                val tCfg = tuningConfig.value
                val processing = activeRequestCount.get() > 0
                val slot = JSONObject().apply {
                    put("id", 0)
                    put("id_task", 0)
                    put("n_ctx", tCfg.maxContextTokens)
                    put("speculative", tCfg.speculativeMode != com.example.model.SpeculativeMode.OFF)
                    put("is_processing", processing)
                    put("params", buildGenerationSettingsJson(tCfg, resolveAdvertisedModelId(cfg, modelState.value as? ModelImportState.Ready)))
                    put("next_token", JSONArray().put(
                        JSONObject().apply {
                            put("has_new_line", false)
                            put("has_next_token", true)
                            put("n_remain", -1)
                            put("n_decoded", 0)
                        }
                    ))
                }
                writeJsonResponse(output, 200, JSONArray().put(slot).toString(), cfg)
                appendLog(req.method, req.rawPath, 200, "slots (busy=$processing)")
            }

            req.method == "GET" && (normPath == "/v1/models" || normPath == "/models") -> {
                val ready = modelState.value as? ModelImportState.Ready
                val modelId = resolveAdvertisedModelId(cfg, ready)
                val modelObj = buildOpenAiModelObject(modelId, cfg, tuningConfig.value)
                val res = JSONObject().apply {
                    put("object", "list")
                    put("data", JSONArray().put(modelObj))
                }.toString()
                writeJsonResponse(output, 200, res, cfg)
                appendLog(req.method, req.rawPath, 200, "model=$modelId")
            }

            req.method == "GET" && (normPath.startsWith("/v1/models/") || normPath.startsWith("/models/")) -> {
                val reqModel = normPath.substringAfterLast("/").ifBlank {
                    resolveAdvertisedModelId(cfg, modelState.value as? ModelImportState.Ready)
                }
                val modelObj = buildOpenAiModelObject(reqModel, cfg, tuningConfig.value)
                writeJsonResponse(output, 200, modelObj.toString(), cfg)
                appendLog(req.method, req.rawPath, 200, "model/$reqModel")
            }

            req.method == "GET" && normPath == "/api/tags" -> {
                val ready = modelState.value as? ModelImportState.Ready
                val modelId = resolveAdvertisedModelId(cfg, ready)
                val tagObj = JSONObject().apply {
                    put("name", modelId)
                    put("model", modelId)
                    put("size", ready?.sizeBytes ?: 2_580_000_000L)
                    put("details", JSONObject().apply {
                        put("format", "gguf")
                        put("family", "gemma")
                        put("parameter_size", "5.1B")
                        put("quantization_level", "Q4_K_M")
                    })
                }
                writeJsonResponse(output, 200, JSONObject().put("models", JSONArray().put(tagObj)).toString(), cfg)
                appendLog(req.method, req.rawPath, 200, "ollama tags")
            }

            req.method == "GET" && normPath == "/api/version" -> {
                writeJsonResponse(output, 200, JSONObject().put("version", "0.5.7").toString(), cfg)
                appendLog(req.method, req.rawPath, 200, "version")
            }

            req.method == "POST" && normPath == "/tokenize" -> {
                val bodyJson = parseJsonObject(req.body)
                val content = bodyJson?.optString("content", "").orEmpty()
                val approxCount = if (content.isEmpty()) 0 else max(1, (content.length / 3.7).toInt())
                val arr = JSONArray()
                for (i in 0 until approxCount) arr.put(100 + (i % 32000))
                val res = JSONObject().put("tokens", arr).put("count", approxCount).toString()
                writeJsonResponse(output, 200, res, cfg)
                appendLog(req.method, req.rawPath, 200, "$approxCount tokens")
            }

            req.method == "POST" && normPath == "/detokenize" -> {
                writeJsonResponse(output, 200, JSONObject().put("content", "").toString(), cfg)
                appendLog(req.method, req.rawPath, 200, "detokenize")
            }

            req.method == "POST" && (normPath == "/v1/chat/completions" || normPath == "/chat/completions") -> {
                handleChatCompletions(req, output, cfg, ollamaMode = false)
            }

            req.method == "POST" && normPath == "/api/chat" -> {
                handleChatCompletions(req, output, cfg, ollamaMode = true)
            }

            req.method == "POST" && (normPath == "/completion" || normPath == "/v1/completions" || normPath == "/completions" || normPath == "/api/generate") -> {
                handleTextCompletions(req, normPath, output, cfg)
            }

            else -> {
                val err = openAiErrorJson("Unknown endpoint: ${req.method} ${req.path}", "invalid_request_error", 404)
                writeJsonResponse(output, 404, err, cfg)
                appendLog(req.method, req.rawPath, 404, "Not found")
            }
        }
    }

    private suspend fun handleChatCompletions(
        req: HttpRequest,
        output: OutputStream,
        cfg: LocalServerConfig,
        ollamaMode: Boolean
    ) {
        val ready = modelState.value as? ModelImportState.Ready
        if (ready == null) {
            val err = openAiErrorJson(
                "No .litertlm model imported in Agnite RT. Open Agnite RT and import your Gemma 4 .litertlm file first.",
                "unavailable_error",
                503
            )
            writeJsonResponse(output, 503, err, cfg)
            appendLog(req.method, req.rawPath, 503, "No model")
            return
        }

        val json = parseJsonObject(req.body)
        if (json == null) {
            writeJsonResponse(output, 400, openAiErrorJson("Invalid JSON request body.", "invalid_request_error", 400), cfg)
            appendLog(req.method, req.rawPath, 400, "Bad JSON")
            return
        }

        val requestedModel = json.optString("model", "").trim()
        val advertisedModel = resolveAdvertisedModelId(cfg, ready)
        if (!cfg.acceptAnyModelAlias && requestedModel.isNotBlank() &&
            requestedModel != advertisedModel && requestedModel != ready.fileName
        ) {
            writeJsonResponse(
                output,
                404,
                openAiErrorJson("Model '$requestedModel' not found. Available: '$advertisedModel'", "invalid_request_error", 404),
                cfg
            )
            appendLog(req.method, req.rawPath, 404, "Unknown model $requestedModel")
            return
        }

        val messages = parseMessages(json.optJSONArray("messages"))
        if (messages.isEmpty()) {
            writeJsonResponse(
                output,
                400,
                openAiErrorJson("Field 'messages' must be a non-empty array.", "invalid_request_error", 400),
                cfg
            )
            appendLog(req.method, req.rawPath, 400, "Empty messages")
            return
        }

        val stream = json.optBoolean("stream", ollamaMode)
        val sampling = parseSampling(json)
        val responseModel = requestedModel.ifBlank { advertisedModel }
        val completionId = "chatcmpl-${UUID.randomUUID().toString().take(12)}"
        val createdSec = System.currentTimeMillis() / 1000L

        trackRequest {
            if (stream) {
                val writeLock = Any()
                val headersWritten = try {
                    synchronized(writeLock) {
                        if (ollamaMode) {
                            writeNdjsonHeaders(output, cfg)
                        } else {
                            writeSseHeaders(output, cfg)
                            // Immediate initial role delta helps React Native / ChatterUI bind the stream
                            val roleChunk = buildOpenAiChatChunk(
                                id = completionId,
                                created = createdSec,
                                model = responseModel,
                                role = "assistant",
                                content = "",
                                finishReason = null
                            )
                            writeSseData(output, roleChunk)
                        }
                    }
                    true
                } catch (_: IOException) {
                    false
                }
                if (!headersWritten) return@trackRequest

                val receivedFirstToken = AtomicBoolean(false)
                val streamBroken = AtomicBoolean(false)

                coroutineScope {
                    val heartbeatJob = if (!ollamaMode) {
                        launch {
                            while (isActive && !receivedFirstToken.get() && !streamBroken.get()) {
                                delay(2000L)
                                if (!receivedFirstToken.get() && !streamBroken.get()) {
                                    synchronized(writeLock) {
                                        try {
                                            output.write(": ping\n\n".toByteArray(StandardCharsets.UTF_8))
                                            output.flush()
                                        } catch (_: IOException) {
                                            streamBroken.set(true)
                                        }
                                    }
                                }
                            }
                        }
                    } else null

                    try {
                        val stats = runner.runServerChatCompletion(
                            modelPath = ready.localPath,
                            backendMode = cfg.backendMode,
                            messages = messages,
                            config = tuningConfig.value,
                            sampling = sampling,
                            onStatusEvent = {
                                serverState.update { it.copy(isEngineWarm = runner.isEngineWarm()) }
                            },
                            onTokenDelta = { delta ->
                                receivedFirstToken.set(true)
                                if (streamBroken.get()) throw IOException("Client disconnected")
                                synchronized(writeLock) {
                                    try {
                                        if (ollamaMode) {
                                            val chunk = JSONObject().apply {
                                                put("model", responseModel)
                                                put("message", JSONObject().put("role", "assistant").put("content", delta))
                                                put("done", false)
                                            }.toString()
                                            output.write((chunk + "\n").toByteArray(StandardCharsets.UTF_8))
                                            output.flush()
                                        } else {
                                            val chunk = buildOpenAiChatChunk(
                                                id = completionId,
                                                created = createdSec,
                                                model = responseModel,
                                                role = null,
                                                content = delta,
                                                finishReason = null
                                            )
                                            writeSseData(output, chunk)
                                        }
                                    } catch (e: IOException) {
                                        streamBroken.set(true)
                                        throw e
                                    }
                                }
                            }
                        )

                        heartbeatJob?.cancel()
                        if (!streamBroken.get()) {
                            synchronized(writeLock) {
                                if (ollamaMode) {
                                    val doneObj = JSONObject().apply {
                                        put("model", responseModel)
                                        put("message", JSONObject().put("role", "assistant").put("content", ""))
                                        put("done", true)
                                        put("eval_count", stats.generatedTokens)
                                        put("prompt_eval_count", stats.promptTokens)
                                    }.toString()
                                    output.write((doneObj + "\n").toByteArray(StandardCharsets.UTF_8))
                                    output.flush()
                                } else {
                                    val finalChunk = buildOpenAiChatChunk(
                                        id = completionId,
                                        created = createdSec,
                                        model = responseModel,
                                        role = null,
                                        content = null,
                                        finishReason = stats.finishReason,
                                        usage = buildUsageJson(stats),
                                        timings = if (cfg.spoofLlamaCpp) buildLlamaTimingsJson(stats) else null
                                    )
                                    writeSseData(output, finalChunk)
                                    output.write("data: [DONE]\n\n".toByteArray(StandardCharsets.UTF_8))
                                    output.flush()
                                }
                            }
                        }

                        updateLastSpeed(stats.decodeTps, stats.prefillTps)
                        appendLog(
                            req.method,
                            req.rawPath,
                            200,
                            "SSE ${stats.generatedTokens} tok @ ${String.format(Locale.US, "%.1f", stats.decodeTps)} t/s"
                        )
                    } finally {
                        heartbeatJob?.cancel()
                    }
                }
            } else {
                val stats = runner.runServerChatCompletion(
                    modelPath = ready.localPath,
                    backendMode = cfg.backendMode,
                    messages = messages,
                    config = tuningConfig.value,
                    sampling = sampling,
                    onStatusEvent = {
                        serverState.update { it.copy(isEngineWarm = runner.isEngineWarm()) }
                    },
                    onTokenDelta = {}
                )

                val body = if (ollamaMode) {
                    JSONObject().apply {
                        put("model", responseModel)
                        put("message", JSONObject().put("role", "assistant").put("content", stats.fullText))
                        put("done", true)
                        put("eval_count", stats.generatedTokens)
                        put("prompt_eval_count", stats.promptTokens)
                    }.toString()
                } else {
                    JSONObject().apply {
                        put("id", completionId)
                        put("object", "chat.completion")
                        put("created", createdSec)
                        put("model", responseModel)
                        put("system_fingerprint", if (cfg.spoofLlamaCpp) "b4890-llamacpp" else "edgetuneg4")
                        put("choices", JSONArray().put(
                            JSONObject().apply {
                                put("index", 0)
                                put("message", JSONObject().apply {
                                    put("role", "assistant")
                                    put("content", stats.fullText)
                                })
                                put("finish_reason", stats.finishReason)
                            }
                        ))
                        put("usage", buildUsageJson(stats))
                        if (cfg.spoofLlamaCpp) {
                            put("timings", buildLlamaTimingsJson(stats))
                        }
                    }.toString()
                }

                writeJsonResponse(output, 200, body, cfg)
                updateLastSpeed(stats.decodeTps, stats.prefillTps)
                appendLog(
                    req.method,
                    req.rawPath,
                    200,
                    "JSON ${stats.generatedTokens} tok @ ${String.format(Locale.US, "%.1f", stats.decodeTps)} t/s"
                )
            }
        }
    }

    private suspend fun handleTextCompletions(
        req: HttpRequest,
        normPath: String,
        output: OutputStream,
        cfg: LocalServerConfig
    ) {
        val ready = modelState.value as? ModelImportState.Ready
        if (ready == null) {
            writeJsonResponse(
                output,
                503,
                openAiErrorJson("No .litertlm model loaded in Agnite RT.", "unavailable_error", 503),
                cfg
            )
            appendLog(req.method, req.rawPath, 503, "No model")
            return
        }

        val json = parseJsonObject(req.body)
        if (json == null) {
            writeJsonResponse(output, 400, openAiErrorJson("Invalid JSON request body.", "invalid_request_error", 400), cfg)
            appendLog(req.method, req.rawPath, 400, "Bad JSON")
            return
        }

        val promptValue = json.opt("prompt")
        val prompt = when (promptValue) {
            is String -> promptValue
            is JSONArray -> if (promptValue.length() > 0) promptValue.optString(0, "") else ""
            null -> ""
            else -> ""
        }
        if (prompt.isEmpty()) {
            writeJsonResponse(output, 400, openAiErrorJson("Missing non-empty 'prompt'.", "invalid_request_error", 400), cfg)
            appendLog(req.method, req.rawPath, 400, "Empty prompt")
            return
        }

        val nativeLlamaCompletion = (normPath == "/completion")
        val ollamaGenerate = (normPath == "/api/generate")
        val stream = json.optBoolean("stream", ollamaGenerate)
        val sampling = parseSampling(json)
        val advertisedModel = resolveAdvertisedModelId(cfg, ready)
        val responseModel = json.optString("model", "").trim().ifBlank { advertisedModel }
        val completionId = "cmpl-${UUID.randomUUID().toString().take(12)}"
        val createdSec = System.currentTimeMillis() / 1000L

        trackRequest {
            if (stream) {
                val writeLock = Any()
                val headersOk = try {
                    synchronized(writeLock) {
                        if (ollamaGenerate) writeNdjsonHeaders(output, cfg) else writeSseHeaders(output, cfg)
                    }
                    true
                } catch (_: IOException) {
                    false
                }
                if (!headersOk) return@trackRequest

                val receivedFirstToken = AtomicBoolean(false)
                val streamBroken = AtomicBoolean(false)

                coroutineScope {
                    val heartbeatJob = if (!ollamaGenerate) {
                        launch {
                            while (isActive && !receivedFirstToken.get() && !streamBroken.get()) {
                                delay(2000L)
                                if (!receivedFirstToken.get() && !streamBroken.get()) {
                                    synchronized(writeLock) {
                                        try {
                                            output.write(": ping\n\n".toByteArray(StandardCharsets.UTF_8))
                                            output.flush()
                                        } catch (_: IOException) {
                                            streamBroken.set(true)
                                        }
                                    }
                                }
                            }
                        }
                    } else null

                    try {
                        val stats = runner.runServerRawCompletion(
                            modelPath = ready.localPath,
                            backendMode = cfg.backendMode,
                            prompt = prompt,
                            config = tuningConfig.value,
                            sampling = sampling,
                            onStatusEvent = {
                                serverState.update { it.copy(isEngineWarm = runner.isEngineWarm()) }
                            },
                            onTokenDelta = { delta ->
                                receivedFirstToken.set(true)
                                if (streamBroken.get()) throw IOException("Client disconnected")
                                synchronized(writeLock) {
                                    try {
                                        if (ollamaGenerate) {
                                            val chunk = JSONObject().apply {
                                                put("model", responseModel)
                                                put("response", delta)
                                                put("done", false)
                                            }.toString()
                                            output.write((chunk + "\n").toByteArray(StandardCharsets.UTF_8))
                                            output.flush()
                                        } else if (nativeLlamaCompletion) {
                                            val chunk = JSONObject().apply {
                                                put("index", 0)
                                                put("content", delta)
                                                put("tokens", JSONArray())
                                                put("stop", false)
                                                put("id_slot", 0)
                                                put("multimodal", false)
                                            }.toString()
                                            writeSseData(output, chunk)
                                        } else {
                                            val chunk = buildOpenAiTextChunk(
                                                id = completionId,
                                                created = createdSec,
                                                model = responseModel,
                                                text = delta,
                                                finishReason = null
                                            )
                                            writeSseData(output, chunk)
                                        }
                                    } catch (e: IOException) {
                                        streamBroken.set(true)
                                        throw e
                                    }
                                }
                            }
                        )

                        heartbeatJob?.cancel()
                        if (!streamBroken.get()) {
                            synchronized(writeLock) {
                                if (ollamaGenerate) {
                                    val doneObj = JSONObject().apply {
                                        put("model", responseModel)
                                        put("response", "")
                                        put("done", true)
                                        put("eval_count", stats.generatedTokens)
                                        put("prompt_eval_count", stats.promptTokens)
                                    }.toString()
                                    output.write((doneObj + "\n").toByteArray(StandardCharsets.UTF_8))
                                    output.flush()
                                } else if (nativeLlamaCompletion) {
                                    val stopChunk = JSONObject().apply {
                                        put("index", 0)
                                        put("content", "")
                                        put("tokens", JSONArray())
                                        put("id_slot", 0)
                                        put("stop", true)
                                        put("model", responseModel)
                                        put("tokens_predicted", stats.generatedTokens)
                                        put("tokens_evaluated", stats.promptTokens)
                                        put("generation_settings", buildGenerationSettingsJson(tuningConfig.value, responseModel))
                                        put("timings", buildLlamaTimingsJson(stats))
                                        put("truncated", false)
                                        put("stopped_eos", stats.finishReason == "stop")
                                        put("stopped_word", false)
                                        put("stopped_limit", stats.finishReason == "length")
                                    }.toString()
                                    writeSseData(output, stopChunk)
                                } else {
                                    val finalChunk = buildOpenAiTextChunk(
                                        id = completionId,
                                        created = createdSec,
                                        model = responseModel,
                                        text = "",
                                        finishReason = stats.finishReason,
                                        usage = buildUsageJson(stats),
                                        timings = if (cfg.spoofLlamaCpp) buildLlamaTimingsJson(stats) else null
                                    )
                                    writeSseData(output, finalChunk)
                                    output.write("data: [DONE]\n\n".toByteArray(StandardCharsets.UTF_8))
                                    output.flush()
                                }
                            }
                        }

                        updateLastSpeed(stats.decodeTps, stats.prefillTps)
                        appendLog(
                            req.method,
                            req.rawPath,
                            200,
                            "RAW SSE ${stats.generatedTokens} tok @ ${String.format(Locale.US, "%.1f", stats.decodeTps)} t/s"
                        )
                    } finally {
                        heartbeatJob?.cancel()
                    }
                }
            } else {
                val stats = runner.runServerRawCompletion(
                    modelPath = ready.localPath,
                    backendMode = cfg.backendMode,
                    prompt = prompt,
                    config = tuningConfig.value,
                    sampling = sampling,
                    onStatusEvent = {
                        serverState.update { it.copy(isEngineWarm = runner.isEngineWarm()) }
                    },
                    onTokenDelta = {}
                )

                val body = when {
                    ollamaGenerate -> JSONObject().apply {
                        put("model", responseModel)
                        put("response", stats.fullText)
                        put("done", true)
                        put("eval_count", stats.generatedTokens)
                        put("prompt_eval_count", stats.promptTokens)
                    }.toString()

                    nativeLlamaCompletion -> JSONObject().apply {
                        put("index", 0)
                        put("content", stats.fullText)
                        put("tokens", JSONArray())
                        put("id_slot", 0)
                        put("stop", true)
                        put("model", responseModel)
                        put("tokens_predicted", stats.generatedTokens)
                        put("tokens_evaluated", stats.promptTokens)
                        put("generation_settings", buildGenerationSettingsJson(tuningConfig.value, responseModel))
                        put("timings", buildLlamaTimingsJson(stats))
                        put("truncated", false)
                        put("stopped_eos", stats.finishReason == "stop")
                        put("stopped_word", false)
                        put("stopped_limit", stats.finishReason == "length")
                    }.toString()

                    else -> JSONObject().apply {
                        put("id", completionId)
                        put("object", "text_completion")
                        put("created", createdSec)
                        put("model", responseModel)
                        put("choices", JSONArray().put(
                            JSONObject().apply {
                                put("text", stats.fullText)
                                put("index", 0)
                                put("logprobs", JSONObject.NULL)
                                put("finish_reason", stats.finishReason)
                            }
                        ))
                        put("usage", buildUsageJson(stats))
                        if (cfg.spoofLlamaCpp) {
                            put("timings", buildLlamaTimingsJson(stats))
                        }
                    }.toString()
                }

                writeJsonResponse(output, 200, body, cfg)
                updateLastSpeed(stats.decodeTps, stats.prefillTps)
                appendLog(
                    req.method,
                    req.rawPath,
                    200,
                    "RAW ${stats.generatedTokens} tok @ ${String.format(Locale.US, "%.1f", stats.decodeTps)} t/s"
                )
            }
        }
    }

    private suspend inline fun trackRequest(crossinline block: suspend () -> Unit) {
        val active = activeRequestCount.incrementAndGet()
        val total = totalRequestCount.incrementAndGet()
        serverState.update {
            it.copy(
                activeRequests = active,
                totalRequests = total,
                isEngineWarm = runner.isEngineWarm()
            )
        }
        try {
            block()
        } finally {
            val remaining = activeRequestCount.decrementAndGet().coerceAtLeast(0)
            serverState.update {
                it.copy(
                    activeRequests = remaining,
                    isEngineWarm = runner.isEngineWarm()
                )
            }
        }
    }

    private fun updateLastSpeed(decodeTps: Double, prefillTps: Double) {
        serverState.update {
            it.copy(
                lastDecodeTps = decodeTps,
                lastPrefillTps = prefillTps,
                isEngineWarm = runner.isEngineWarm()
            )
        }
    }

    private fun appendLog(method: String, path: String, statusCode: Int, detail: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val entry = ServerLogEntry(
            id = logIdSeq.getAndIncrement(),
            timestampLabel = ts,
            method = method,
            path = path,
            statusCode = statusCode,
            detail = detail
        )
        serverState.update { state ->
            val updated = (listOf(entry) + state.logs).take(30)
            state.copy(logs = updated)
        }
    }

    private fun resolveAdvertisedModelId(cfg: LocalServerConfig, ready: ModelImportState.Ready?): String {
        val custom = cfg.spoofedModelId.trim()
        return if (custom.isNotEmpty()) custom else (ready?.fileName ?: "gemma-4-e2b-it-Q4_K_M.gguf")
    }

    private fun buildOpenAiModelObject(
        modelId: String,
        cfg: LocalServerConfig,
        tCfg: TuningConfig
    ): JSONObject = JSONObject().apply {
        put("id", modelId)
        put("object", "model")
        put("created", 1_740_000_000L)
        put("owned_by", if (cfg.spoofLlamaCpp) "llamacpp" else "edgetuneg4")
        put("meta", JSONObject().apply {
            put("vocab_type", 2)
            put("n_vocab", 262_144)
            put("n_ctx_train", tCfg.maxContextTokens)
            put("n_embd", 2048)
            put("n_layer", 35)
            put("n_params", 5_100_000_000L)
            put("size", 2_580_000_000L)
        })
    }

    private fun buildGenerationSettingsJson(tCfg: TuningConfig, modelId: String): JSONObject =
        JSONObject().apply {
            put("model", modelId)
            put("n_ctx", tCfg.maxContextTokens)
            put("n_predict", -1)
            put("temperature", tCfg.temperature.toDouble())
            put("top_k", tCfg.topK)
            put("top_p", tCfg.topP.toDouble())
            put("threads", tCfg.cpuThreads)
        }

    private fun buildUsageJson(stats: LiteRtLmRunner.ApiCompletionStats): JSONObject =
        JSONObject().apply {
            put("prompt_tokens", stats.promptTokens)
            put("completion_tokens", stats.generatedTokens)
            put("total_tokens", stats.promptTokens + stats.generatedTokens)
        }

    private fun buildLlamaTimingsJson(stats: LiteRtLmRunner.ApiCompletionStats): JSONObject =
        JSONObject().apply {
            put("prompt_n", stats.promptTokens)
            put("prompt_ms", stats.prefillMs.toDouble())
            put("prompt_per_token_ms", stats.prefillMs.toDouble() / max(1, stats.promptTokens))
            put("prompt_per_second", stats.prefillTps)
            put("predicted_n", stats.generatedTokens)
            put("predicted_ms", stats.decodeMs.toDouble())
            put("predicted_per_token_ms", stats.decodeMs.toDouble() / max(1, stats.generatedTokens))
            put("predicted_per_second", stats.decodeTps)
        }

    private fun buildOpenAiChatChunk(
        id: String,
        created: Long,
        model: String,
        role: String?,
        content: String?,
        finishReason: String?,
        usage: JSONObject? = null,
        timings: JSONObject? = null
    ): String {
        val delta = JSONObject()
        if (role != null) delta.put("role", role)
        if (content != null) delta.put("content", content)
        return JSONObject().apply {
            put("id", id)
            put("object", "chat.completion.chunk")
            put("created", created)
            put("model", model)
            put("choices", JSONArray().put(
                JSONObject().apply {
                    put("index", 0)
                    put("delta", delta)
                    put("finish_reason", finishReason ?: JSONObject.NULL)
                }
            ))
            if (usage != null) put("usage", usage)
            if (timings != null) put("timings", timings)
        }.toString()
    }

    private fun buildOpenAiTextChunk(
        id: String,
        created: Long,
        model: String,
        text: String,
        finishReason: String?,
        usage: JSONObject? = null,
        timings: JSONObject? = null
    ): String = JSONObject().apply {
        put("id", id)
        put("object", "text_completion")
        put("created", created)
        put("model", model)
        put("choices", JSONArray().put(
            JSONObject().apply {
                put("text", text)
                put("index", 0)
                put("logprobs", JSONObject.NULL)
                put("finish_reason", finishReason ?: JSONObject.NULL)
            }
        ))
        if (usage != null) put("usage", usage)
        if (timings != null) put("timings", timings)
    }.toString()

    private fun openAiErrorJson(message: String, type: String, code: Int): String =
        JSONObject().put(
            "error",
            JSONObject().apply {
                put("message", message)
                put("type", type)
                put("code", code)
            }
        ).toString()

    private fun parseMessages(arr: JSONArray?): List<LiteRtLmRunner.ApiMessageInput> {
        if (arr == null) return emptyList()
        val result = ArrayList<LiteRtLmRunner.ApiMessageInput>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val role = obj.optString("role", "user").ifBlank { "user" }
            val rawContent = obj.opt("content")
            val text = when (rawContent) {
                is String -> rawContent
                is JSONArray -> buildString {
                    for (j in 0 until rawContent.length()) {
                        val part = rawContent.opt(j)
                        if (part is JSONObject && part.optString("type") == "text") {
                            if (isNotEmpty()) append('\n')
                            append(part.optString("text", ""))
                        } else if (part is String) {
                            if (isNotEmpty()) append('\n')
                            append(part)
                        }
                    }
                }
                null -> ""
                else -> ""
            }
            if (text.isNotEmpty() || role == "user") {
                result.add(LiteRtLmRunner.ApiMessageInput(role = role, content = text))
            }
        }
        return result
    }

    private fun parseSampling(json: JSONObject): LiteRtLmRunner.ApiSamplingOverride {
        val temp = if (json.has("temperature") && !json.isNull("temperature")) json.optDouble("temperature") else null
        val topP = if (json.has("top_p") && !json.isNull("top_p")) json.optDouble("top_p") else null
        val topK = if (json.has("top_k") && !json.isNull("top_k")) json.optInt("top_k") else null
        val maxOut = when {
            json.has("max_completion_tokens") && !json.isNull("max_completion_tokens") -> json.optInt("max_completion_tokens")
            json.has("max_tokens") && !json.isNull("max_tokens") -> json.optInt("max_tokens")
            json.has("n_predict") && !json.isNull("n_predict") -> json.optInt("n_predict")
            else -> null
        }?.takeIf { it > 0 }

        val stops = mutableListOf<String>()
        when (val stopVal = json.opt("stop")) {
            is String -> if (stopVal.isNotEmpty()) stops.add(stopVal)
            is JSONArray -> {
                for (i in 0 until stopVal.length()) {
                    val s = stopVal.optString(i, "")
                    if (s.isNotEmpty()) stops.add(s)
                }
            }
        }
        return LiteRtLmRunner.ApiSamplingOverride(
            temperature = temp,
            topP = topP,
            topK = topK,
            maxOutputTokens = maxOut,
            stopSequences = stops
        )
    }

    private fun parseJsonObject(raw: String): JSONObject? =
        runCatching { JSONObject(raw.trim().ifEmpty { "{}" }) }.getOrNull()

    private fun isAuthorized(headers: Map<String, String>, cfg: LocalServerConfig): Boolean {
        val requiredKey = cfg.apiKey.trim()
        if (requiredKey.isEmpty()) return true
        val auth = headers["authorization"].orEmpty()
        val bearer = if (auth.startsWith("Bearer ", ignoreCase = true)) {
            auth.substring(7).trim()
        } else {
            auth.trim()
        }
        val xKey = headers["x-api-key"].orEmpty().trim()
        return bearer == requiredKey || xKey == requiredKey
    }

    private fun normalizePath(raw: String): String {
        var clean = raw.substringBefore('?').trim()
        while (clean.contains("//")) {
            clean = clean.replace("//", "/")
        }
        // Handle clients that prepend /v1 onto a base URL that already ends with /v1
        if (clean.startsWith("/v1/v1/")) {
            clean = clean.removePrefix("/v1")
        }
        if (clean.length > 1 && clean.endsWith("/")) {
            clean = clean.dropLast(1)
        }
        return clean.ifEmpty { "/" }
    }

    private fun readHttpRequest(input: BufferedInputStream): HttpRequest? {
        val headerBytes = ByteArrayOutputStream(1024)
        var prev3 = -1
        var prev2 = -1
        var prev1 = -1
        while (true) {
            val b = input.read()
            if (b == -1) {
                if (headerBytes.size() == 0) return null
                break
            }
            headerBytes.write(b)
            if (headerBytes.size() > 64 * 1024) {
                throw IOException("HTTP headers too large")
            }
            if ((prev3 == '\r'.code && prev2 == '\n'.code && prev1 == '\r'.code && b == '\n'.code) ||
                (prev1 == '\n'.code && b == '\n'.code)
            ) {
                break
            }
            prev3 = prev2
            prev2 = prev1
            prev1 = b
        }

        val headerStr = headerBytes.toString(StandardCharsets.UTF_8.name())
        val lines = headerStr.split("\r\n", "\n").filter { it.isNotEmpty() }
        if (lines.isEmpty()) return null

        val requestLineParts = lines.first().split(' ')
        if (requestLineParts.size < 2) return null
        val method = requestLineParts[0].trim().uppercase(Locale.US)
        val rawTarget = requestLineParts[1].trim()
        val pathOnly = rawTarget.substringBefore('?')

        val headers = LinkedHashMap<String, String>()
        for (i in 1 until lines.size) {
            val idx = lines[i].indexOf(':')
            if (idx > 0) {
                val k = lines[i].substring(0, idx).trim().lowercase(Locale.US)
                val v = lines[i].substring(idx + 1).trim()
                headers[k] = v
            }
        }

        val transferEncoding = headers["transfer-encoding"].orEmpty().lowercase(Locale.US)
        val contentLength = headers["content-length"]?.toIntOrNull()?.coerceIn(0, 4 * 1024 * 1024) ?: 0

        val bodyBytes = when {
            transferEncoding.contains("chunked") -> readChunkedBody(input)
            contentLength > 0 -> readFixedBody(input, contentLength)
            else -> ByteArray(0)
        }

        return HttpRequest(
            method = method,
            rawPath = rawTarget,
            path = pathOnly,
            headers = headers,
            body = String(bodyBytes, StandardCharsets.UTF_8)
        )
    }

    private fun readFixedBody(input: InputStream, length: Int): ByteArray {
        val out = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = input.read(out, offset, length - offset)
            if (read == -1) break
            offset += read
        }
        return if (offset == length) out else out.copyOf(offset)
    }

    private fun readChunkedBody(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            val sizeLine = readAsciiLine(input) ?: break
            val chunkSize = sizeLine.substringBefore(';').trim().toIntOrNull(16) ?: break
            if (chunkSize <= 0) {
                // Consume trailing headers/CRLF if present
                readAsciiLine(input)
                break
            }
            if (out.size() + chunkSize > 4 * 1024 * 1024) {
                throw IOException("Request body too large")
            }
            val chunk = readFixedBody(input, chunkSize)
            out.write(chunk)
            // Consume CRLF after chunk
            val cr = input.read()
            if (cr == '\r'.code) input.read()
        }
        return out.toByteArray()
    }

    private fun readAsciiLine(input: InputStream): String? {
        val buf = ByteArrayOutputStream(64)
        while (true) {
            val b = input.read()
            if (b == -1) return if (buf.size() == 0) null else buf.toString(StandardCharsets.UTF_8.name())
            if (b == '\n'.code) break
            if (b != '\r'.code) buf.write(b)
        }
        return buf.toString(StandardCharsets.UTF_8.name())
    }

    private fun writeJsonResponse(
        output: OutputStream,
        statusCode: Int,
        jsonBody: String?,
        cfg: LocalServerConfig
    ) {
        val bodyBytes = jsonBody?.toByteArray(StandardCharsets.UTF_8) ?: ByteArray(0)
        val header = buildString {
            append("HTTP/1.1 ").append(statusCode).append(' ').append(reasonPhrase(statusCode)).append("\r\n")
            if (jsonBody != null) {
                append("Content-Type: application/json; charset=utf-8\r\n")
            }
            append("Content-Length: ").append(bodyBytes.size).append("\r\n")
            appendCommonHeaders(cfg)
            append("\r\n")
        }.toByteArray(StandardCharsets.UTF_8)
        output.write(header)
        if (bodyBytes.isNotEmpty()) output.write(bodyBytes)
        output.flush()
    }

    private fun writeSseHeaders(output: OutputStream, cfg: LocalServerConfig) {
        val header = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: text/event-stream; charset=utf-8\r\n")
            append("Cache-Control: no-cache, no-transform\r\n")
            append("X-Accel-Buffering: no\r\n")
            appendCommonHeaders(cfg)
            append("\r\n")
        }.toByteArray(StandardCharsets.UTF_8)
        output.write(header)
        output.flush()
    }

    private fun writeNdjsonHeaders(output: OutputStream, cfg: LocalServerConfig) {
        val header = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: application/x-ndjson; charset=utf-8\r\n")
            append("Cache-Control: no-cache\r\n")
            appendCommonHeaders(cfg)
            append("\r\n")
        }.toByteArray(StandardCharsets.UTF_8)
        output.write(header)
        output.flush()
    }

    private fun StringBuilder.appendCommonHeaders(cfg: LocalServerConfig) {
        if (cfg.spoofLlamaCpp) {
            append("Server: llama.cpp\r\n")
            append("X-Powered-By: llama.cpp\r\n")
        } else {
            append("Server: EdgeTuneG4\r\n")
        }
        append("Access-Control-Allow-Origin: *\r\n")
        append("Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n")
        append("Access-Control-Allow-Headers: *\r\n")
        append("Connection: close\r\n")
    }

    private fun writeSseData(output: OutputStream, jsonPayload: String) {
        val line = "data: $jsonPayload\n\n"
        output.write(line.toByteArray(StandardCharsets.UTF_8))
        output.flush()
    }

    private fun reasonPhrase(code: Int): String = when (code) {
        200 -> "OK"
        204 -> "No Content"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        404 -> "Not Found"
        500 -> "Internal Server Error"
        503 -> "Service Unavailable"
        else -> "OK"
    }

    private fun resolveDeviceLanIpv4(): String? = runCatching {
        val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
        while (interfaces.hasMoreElements()) {
            val nif = interfaces.nextElement()
            if (!nif.isUp || nif.isLoopback) continue
            val addrs = nif.inetAddresses
            while (addrs.hasMoreElements()) {
                val addr = addrs.nextElement()
                if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                    return addr.hostAddress
                }
            }
        }
        null
    }.getOrNull()
}
