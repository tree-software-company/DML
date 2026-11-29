package interpreter

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.ConnectException
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.HttpTimeoutException
import java.nio.ByteBuffer
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.ExecutionException
import java.util.concurrent.Flow
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

class HttpAiTransport(
    private val requestTimeout: Duration = DEFAULT_REQUEST_TIMEOUT
) : AiTransport {

    companion object {
        val DEFAULT_REQUEST_TIMEOUT: Duration = Duration.ofSeconds(120)
        val CONNECT_TIMEOUT: Duration = Duration.ofSeconds(10)
        const val MAX_RESPONSE_BYTES = 1024 * 1024
    }

    private class ResponseTooLargeException : IOException()

    private class LimitedBodySubscriber(private val limit: Int) : HttpResponse.BodySubscriber<ByteArray> {
        private val result = CompletableFuture<ByteArray>()
        private val buffer = ByteArrayOutputStream()
        private var subscription: Flow.Subscription? = null

        override fun getBody(): CompletionStage<ByteArray> = result

        override fun onSubscribe(subscription: Flow.Subscription) {
            this.subscription = subscription
            subscription.request(Long.MAX_VALUE)
        }

        override fun onNext(items: List<ByteBuffer>) {
            if (result.isDone) {
                return
            }
            for (item in items) {
                if (buffer.size().toLong() + item.remaining() > limit) {
                    subscription?.cancel()
                    result.completeExceptionally(ResponseTooLargeException())
                    return
                }
                val bytes = ByteArray(item.remaining())
                item.get(bytes)
                buffer.write(bytes)
            }
        }

        override fun onError(throwable: Throwable) {
            result.completeExceptionally(throwable)
        }

        override fun onComplete() {
            result.complete(buffer.toByteArray())
        }
    }

    private val client: HttpClient by lazy {
        HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(CONNECT_TIMEOUT)
            .build()
    }

    override fun post(request: AiHttpRequest): AiHttpResponse {
        val builder = HttpRequest.newBuilder(request.uri)
            .timeout(requestTimeout)
            .POST(HttpRequest.BodyPublishers.ofString(request.body))
        request.headers.forEach { (name, value) -> builder.header(name, value) }

        val future = client.sendAsync(builder.build()) { LimitedBodySubscriber(MAX_RESPONSE_BYTES) }
        val response = try {
            future.get(requestTimeout.toMillis(), TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            future.cancel(true)
            throw timedOut()
        } catch (e: InterruptedException) {
            future.cancel(true)
            Thread.currentThread().interrupt()
            throw RuntimeException("AI request was interrupted")
        } catch (e: ExecutionException) {
            throw failureFor(e.cause)
        }

        return AiHttpResponse(response.statusCode(), response.body().toString(Charsets.UTF_8))
    }

    private fun timedOut(): RuntimeException =
        RuntimeException("AI request timed out after ${requestTimeout.toSeconds()} seconds")

    private fun failureFor(cause: Throwable?): RuntimeException = when {
        cause is ResponseTooLargeException || cause?.cause is ResponseTooLargeException ->
            RuntimeException("AI response is larger than ${MAX_RESPONSE_BYTES / (1024 * 1024)} MiB")
        cause is HttpTimeoutException -> timedOut()
        cause is ConnectException -> RuntimeException("AI request failed: could not connect to the AI server")
        else -> RuntimeException("AI request failed: connection error")
    }
}
