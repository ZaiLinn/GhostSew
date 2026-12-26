/*
 * Ported from /tmp/port-review/Pixiv-Patched (Piracola, GPL-3.0):
 * - patches/src/main/kotlin/app/morphe/patches/pixiv/searchranking/PixivSearchRankingPatch.kt
 * - extensions/pixiv/src/main/kotlin/app/morphe/extension/pixiv/search/SearchRankingHelper.kt
 *   (interceptor logic inlined below)
 *
 * The build-time patch injected `SearchRankingHelper.install(builder)` into
 * `OkHttpClient.<init>(Builder)` right after its super() call; the runtime equivalent hooks the
 * same constructor before its body runs and adds the interceptor to the builder whose lists the
 * body then copies into the client. Hooking the constructor (not `Builder.build()`) catches the
 * `new OkHttpClient()` client too - Retrofit's default call factory - whose builder never goes
 * through `build()`.
 *
 * The source's companion bookmark-count floor (BookmarkThreshold) is not ported: with the UI
 * removed its fixed defaults are a no-op (floor 0, absolute mode), and its on/off toggle is a
 * settings-page feature. The preview mode itself is fixed on: the source's off/preview switch
 * was a settings-page row, and the module exposes this patch as a plain switch.
 */

package io.github.nexalloy.revanced.pixiv

import app.morphe.extension.shared.Logger
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.patch
import org.json.JSONObject
import java.lang.reflect.InvocationHandler
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy

/** The sort order the Popular tab asks for once the premium check is bypassed. */
private const val PIXIV_POPULAR_SORT = "popular_desc"

/** A search endpoint, its free popularity preview, and where the items sit in the payload. */
private class PixivSearchPreviewTarget(val searchPath: String, val previewPath: String, val itemsKey: String)

private val PIXIV_SEARCH_PREVIEW_TARGETS = listOf(
    PixivSearchPreviewTarget("/v1/search/illust", "/v1/search/popular-preview/illust", "illusts"),
    PixivSearchPreviewTarget("/v1/search/novel", "/v1/search/popular-preview/novel", "novels"),
)

/** The parameters carried over from the search request to the preview request. */
private val PIXIV_SEARCH_PREVIEW_PARAMS = listOf(
    "word",
    "search_target",
    "search_ai_type",
    "start_date",
    "end_date",
    "filter",
    "include_translated_tag_results",
    "merge_plain_keyword_results",
)

/**
 * `okhttp3.OkHttpClient.<init>(OkHttpClient$Builder)` - unobfuscated in the host (verified on
 * 6.205.0, classes4.dex), so no version guard is needed: the class and this constructor are
 * part of the stable okhttp 4 API, not of Pixiv's renaming.
 */
internal val pixivOkHttpClientCtor = findMethodDirect {
    findMethod {
        matcher {
            declaredClass("okhttp3.OkHttpClient")
            name("<init>")
            paramTypes("okhttp3.OkHttpClient\$Builder")
        }
    }.single()
}

/** Invokes and rethrows the invocation's cause, so network errors keep their real type. */
private fun Method.invokeUnwrapping(receiver: Any?, vararg args: Any?): Any? = try {
    invoke(receiver, *args)
} catch (e: InvocationTargetException) {
    throw e.cause ?: e
}

/**
 * The okhttp3 surface the interceptor uses, resolved once from the host. The host ships an
 * unobfuscated okhttp 4.x (verified on 6.205.0: every member below is present with exactly this
 * shape), so the reflection is by name; nothing from the module's own okhttp dependency is
 * referenced at runtime. Any missing member fails the construction and the patch skips.
 */
private class PixivSearchPreviewApi(loader: ClassLoader) {
    val interceptorClass = loader.loadClass("okhttp3.Interceptor")
    val builderInterceptors: Method
    private val builderAddInterceptor: Method
    private val chainRequest: Method
    private val chainProceed: Method
    private val requestUrl: Method
    private val requestNewBuilder: Method
    private val requestBuilderUrl: Method
    private val requestBuilderBuild: Method
    private val urlEncodedPath: Method
    private val urlQueryParameter: Method
    private val urlNewBuilder: Method
    private val urlBuilderEncodedPath: Method
    private val urlBuilderQuery: Method
    private val urlBuilderAddQueryParameter: Method
    private val urlBuilderBuild: Method
    private val responseBody: Method
    private val responseNewBuilder: Method
    private val responseRemoveHeader: Method
    private val responseBuilderBody: Method
    private val responseBuilderBuild: Method
    private val bodyString: Method
    private val bodyContentType: Method
    private val bodyCreate: Method

    init {
        val chainClass = loader.loadClass("okhttp3.Interceptor\$Chain")
        val requestClass = loader.loadClass("okhttp3.Request")
        val requestBuilderClass = loader.loadClass("okhttp3.Request\$Builder")
        val urlClass = loader.loadClass("okhttp3.HttpUrl")
        val urlBuilderClass = loader.loadClass("okhttp3.HttpUrl\$Builder")
        val responseClass = loader.loadClass("okhttp3.Response")
        val responseBuilderClass = loader.loadClass("okhttp3.Response\$Builder")
        val responseBodyClass = loader.loadClass("okhttp3.ResponseBody")
        val mediaTypeClass = loader.loadClass("okhttp3.MediaType")
        val builderClass = loader.loadClass("okhttp3.OkHttpClient\$Builder")

        builderInterceptors = builderClass.getMethod("interceptors")
        builderAddInterceptor = builderClass.getMethod("addInterceptor", interceptorClass)
        chainRequest = chainClass.getMethod("request")
        chainProceed = chainClass.getMethod("proceed", requestClass)
        requestUrl = requestClass.getMethod("url")
        requestNewBuilder = requestClass.getMethod("newBuilder")
        requestBuilderUrl = requestBuilderClass.getMethod("url", urlClass)
        requestBuilderBuild = requestBuilderClass.getMethod("build")
        urlEncodedPath = urlClass.getMethod("encodedPath")
        urlQueryParameter = urlClass.getMethod("queryParameter", String::class.java)
        urlNewBuilder = urlClass.getMethod("newBuilder")
        urlBuilderEncodedPath = urlBuilderClass.getMethod("encodedPath", String::class.java)
        urlBuilderQuery = urlBuilderClass.getMethod("query", String::class.java)
        urlBuilderAddQueryParameter = urlBuilderClass.getMethod(
            "addQueryParameter", String::class.java, String::class.java,
        )
        urlBuilderBuild = urlBuilderClass.getMethod("build")
        responseBody = responseClass.getMethod("body")
        responseNewBuilder = responseClass.getMethod("newBuilder")
        responseRemoveHeader = responseBuilderClass.getMethod("removeHeader", String::class.java)
        responseBuilderBody = responseBuilderClass.getMethod("body", responseBodyClass)
        responseBuilderBuild = responseBuilderClass.getMethod("build")
        bodyString = responseBodyClass.getMethod("string")
        bodyContentType = responseBodyClass.getMethod("contentType")
        bodyCreate = responseBodyClass.getMethod("create", String::class.java, mediaTypeClass)
    }

    /**
     * Rewrites a `sort=popular_desc` search request to its preview counterpart, proceeds, and
     * turns the preview payload (`{items, search_span_limit}`) into the search payload the
     * caller expects (`{items, next_url}`). Every other request passes straight through.
     * If building the preview request fails, send the original request. After reading a preview
     * body, always rebuild it, using the original text if the JSON cannot be rewritten.
     */
    fun intercept(chain: Any): Any? {
        val request = chainRequest.invokeUnwrapping(chain)!!
        val url = requestUrl.invokeUnwrapping(request)!!
        val path = urlEncodedPath.invokeUnwrapping(url) as? String
        val target = PIXIV_SEARCH_PREVIEW_TARGETS.firstOrNull { it.searchPath == path }
            ?: return chainProceed.invokeUnwrapping(chain, request)
        val sort = runCatching { urlQueryParameter.invokeUnwrapping(url, "sort") as? String }.getOrNull()
        if (sort != PIXIV_POPULAR_SORT) return chainProceed.invokeUnwrapping(chain, request)
        val previewRequest = runCatching { buildPreviewRequest(request, url, target) }.getOrNull()
            ?: return chainProceed.invokeUnwrapping(chain, request)
        val response = chainProceed.invokeUnwrapping(chain, previewRequest) ?: return null
        val body = responseBody.invokeUnwrapping(response) ?: return response
        val contentType = runCatching { bodyContentType.invokeUnwrapping(body) }.getOrNull()
        // Reading consumes the stream; a read failure propagates the way any broken response does.
        val text = bodyString.invokeUnwrapping(body) as String
        val served = runCatching {
            val root = JSONObject(text)
            val container = root.optJSONObject("body") ?: root
            val items = container.optJSONArray(target.itemsKey)
            if (items == null) {
                text
            } else {
                container.put(target.itemsKey, items)
                container.put("next_url", JSONObject.NULL)
                root.toString()
            }
        }.getOrDefault(text)
        return rebuildBody(response, served, contentType)
    }

    private fun buildPreviewRequest(request: Any, url: Any, target: PixivSearchPreviewTarget): Any? {
        val urlBuilder = urlNewBuilder.invokeUnwrapping(url)!!
        urlBuilderEncodedPath.invokeUnwrapping(urlBuilder, target.previewPath)
        // The preview endpoint takes its own parameter set; the search's sort and paging do not.
        urlBuilderQuery.invokeUnwrapping(urlBuilder, *arrayOfNulls<Any>(1))
        for (name in PIXIV_SEARCH_PREVIEW_PARAMS) {
            val value = runCatching { urlQueryParameter.invokeUnwrapping(url, name) as? String }.getOrNull()
                ?: continue
            urlBuilderAddQueryParameter.invokeUnwrapping(urlBuilder, name, value)
        }
        val previewUrl = urlBuilderBuild.invokeUnwrapping(urlBuilder)!!
        val requestBuilder = requestNewBuilder.invokeUnwrapping(request)!!
        requestBuilderUrl.invokeUnwrapping(requestBuilder, previewUrl)
        return requestBuilderBuild.invokeUnwrapping(requestBuilder)
    }

    private fun rebuildBody(response: Any, text: String, contentType: Any?): Any? {
        val newBody = bodyCreate.invokeUnwrapping(null, text, contentType)!!
        val builder = responseNewBuilder.invokeUnwrapping(response)!!
        responseRemoveHeader.invokeUnwrapping(builder, "Content-Length")
        responseRemoveHeader.invokeUnwrapping(builder, "Content-Encoding")
        responseBuilderBody.invokeUnwrapping(builder, newBody)
        return responseBuilderBuild.invokeUnwrapping(builder)
    }

    /** Installs the single interceptor instance into a builder, idempotently. */
    fun install(builder: Any, interceptor: Any) {
        val installed = runCatching {
            builderInterceptors.invokeUnwrapping(builder) as? List<*>
        }.getOrNull()
        if (installed?.any { it === interceptor } == true) return
        builderAddInterceptor.invokeUnwrapping(builder, interceptor)
    }
}

/** The `okhttp3.Interceptor` implementation, as a proxy over the host's own interface. */
private class PixivSearchPreviewInterceptor(private val api: PixivSearchPreviewApi) : InvocationHandler {
    override fun invoke(proxy: Any, method: Method, args: Array<Any?>?): Any? = when (method.name) {
        "intercept" -> {
            val chain = args?.firstOrNull() ?: return null
            api.intercept(chain)
        }
        "toString" -> "GhostSewPixivSearchPreviewInterceptor"
        "hashCode" -> System.identityHashCode(proxy)
        "equals" -> proxy === args?.firstOrNull()
        else -> null
    }
}

/**
 * Gives the Popular search tab something to show on a free account.
 *
 * Pixiv answers `/v1/search/illust?sort=popular_desc` (and the novel equivalent) with the
 * plain date order for a non-premium account, so the tab looks exactly like "Newest". Instead
 * of fighting the server, the interceptor rewrites that single request to Pixiv's free
 * popularity preview endpoint (a real popularity ranking of about thirty works) and reshapes
 * the payload as a search page. All other traffic passes through untouched.
 *
 * Fixed defaults: the preview rewrite is always on while the patch is enabled (the source's
 * off/preview settings switch is gone); its companion bookmark-count floor is not ported (its
 * fixed default is off). Depends on PixivPopularSearchUnlock - without it the app never sends
 * `sort=popular_desc`, so the dependency is applied automatically even if its own toggle is
 * off. Fail-closed: when okhttp or any needed member is missing, the patch logs and skips
 * without hooking.
 */
val PixivSearchRanking = patch(
    name = "Search ranking preview",
    description = "Fill the Popular tab of illust and novel search with Pixiv's free popularity " +
        "preview (about 30 works) by rewriting the popular_desc search request to the " +
        "popular-preview endpoint; all other traffic passes through untouched. Applies " +
        "Unlock popular search automatically. (Pixiv 6.205.0)",
    use = false,
) {
    val clientCtor = runCatching { ::pixivOkHttpClientCtor.member }.getOrNull()
    if (clientCtor == null) {
        Logger.printInfo { "GhostSew Pixiv: OkHttpClient builder constructor not found, search ranking skipped" }
        return@patch
    }
    val api = runCatching { PixivSearchPreviewApi(classLoader) }.getOrNull()
    if (api == null) {
        Logger.printInfo { "GhostSew Pixiv: okhttp3 surface incomplete, search ranking skipped" }
        return@patch
    }
    val interceptor = Proxy.newProxyInstance(
        api.interceptorClass.classLoader,
        arrayOf(api.interceptorClass),
        PixivSearchPreviewInterceptor(api),
    )

    dependsOn(PixivPopularSearchUnlock)

    // Before the constructor copies the builder's lists into the client, so the interceptor
    // travels with every OkHttpClient the app builds, Retrofit's default call factory included.
    clientCtor.hookMethod {
        before { param ->
            val builder = param.args.firstOrNull() ?: return@before
            runCatching { api.install(builder, interceptor) }
                .onFailure { XposedBridge.log(it) }
        }
    }
    Logger.printInfo { "GhostSew Pixiv: search ranking preview interceptor installed" }
}
