package io.github.wordbar.update

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

// 开关和 SDK 回调在主线程串行处理。极光的状态回调没有请求 ID，每次只等待一次查询。
internal class PushRegistration(private val scope: CoroutineScope, private val service: Service) {
    interface Service {
        val consent: Boolean
        var needsStop: Boolean
        fun initialize()
        fun query()
        fun resume()
        fun stop()
        fun failed()
    }

    private var requested = false
    private var task: Job? = null
    private var pending: CompletableDeferred<Int>? = null

    fun enable() {
        if (!service.consent || requested) return
        task?.cancel()
        // 自首次调用 SDK 起保留此标记，直到成功停止，进程重建后仍可补偿撤回操作。
        service.needsStop = true
        service.initialize()
        requested = true
        task = scope.launch {
            val running = try {
                when (status()) {
                    0 -> true
                    1 -> {
                        if (!service.consent) return@launch
                        service.resume()
                        delay(1_000)
                        service.consent && status() == 0
                    }
                    else -> false
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (!running && requested && service.consent) service.failed()
        }
    }

    private suspend fun status(): Int? {
        val response = CompletableDeferred<Int>()
        pending = response
        return try {
            service.query()
            withTimeoutOrNull(15_000) { response.await() }
        } finally {
            if (pending === response) pending = null
        }
    }

    fun command(command: Int, errorCode: Int) {
        if (!requested || !service.consent) return
        when (command) {
            2003 -> pending?.complete(errorCode)
            0 -> if (errorCode != 0) service.failed() // 注册失败也可能在状态查询成功后到达。
        }
    }

    fun disable() {
        if (service.consent) return
        requested = false
        task?.cancel()
        pending = null
        if (!stopIfNeeded()) {
            task = scope.launch {
                delay(5_000)
                stopIfNeeded()
            }
        }
    }

    private fun stopIfNeeded(): Boolean {
        if (!service.needsStop || service.consent) return true
        return runCatching {
            service.stop()
            service.needsStop = false
        }.isSuccess
    }
}
