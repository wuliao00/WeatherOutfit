package com.jianyi.outfit.data.repository

import com.jianyi.outfit.data.local.dao.WeatherCacheDao
import com.jianyi.outfit.data.local.entity.WeatherCacheEntity
import com.jianyi.outfit.data.model.WeatherDataSource
import com.jianyi.outfit.data.remote.LatLonWeatherResponse
import com.jianyi.outfit.data.remote.NowInfo
import com.jianyi.outfit.data.remote.WeatherApi
import com.jianyi.outfit.data.remote.WeatherCacheCodec
import com.jianyi.outfit.data.remote.WeatherResponse
import com.jianyi.outfit.platform.currentTimeMillis
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class WeatherRepositoryImplTest {

    @Test
    fun `zero degrees is valid network weather and is cached`() = runTest {
        val dao = FakeWeatherCacheDao()
        val repository = repository(FakeWeatherApi(validResponse(temperature = 0.0)), dao)

        val weather = repository.byAddress(PROVINCE, CITY).getOrThrow()

        assertEquals(0.0, weather.temperature)
        assertEquals(WeatherDataSource.NETWORK, weather.source)
        assertNotNull(dao.rows[CACHE_KEY])
        assertEquals(1, dao.putCount)
    }

    @Test
    fun `future cache timestamp is stale and cannot block valid network weather`() = runTest {
        val dao = FakeWeatherCacheDao(cacheEntity(validResponse(8.0), testScheduler.currentTime + 1000L))
        val repository = repository(FakeWeatherApi(validResponse(16.0)), dao)

        assertEquals(16.0, repository.byAddress(PROVINCE, CITY).getOrThrow().temperature)
        assertEquals(1, dao.putCount)
    }

    @Test
    fun `cache read failure returns network weather without false stale fallback`() = runTest {
        val dao = FakeWeatherCacheDao(getError = IllegalStateException("read failed"))
        val repository = repository(FakeWeatherApi(validResponse(22.0)), dao)

        val weather = repository.byAddress(PROVINCE, CITY).getOrThrow()
        assertEquals(22.0, weather.temperature)
        assertEquals(WeatherDataSource.NETWORK, weather.source)
    }

    @Test
    fun `invalid successful lat lon response falls back to preserved cache`() = runTest {
        val dao = FakeWeatherCacheDao()
        val repository = repository(
            FakeWeatherApi(latLon = LatLonWeatherResponse(code = 200, name = "北京", weather = "晴")),
            dao
        )

        assertTrue(repository.byLatLon(39.0, 116.0, force = true).isFailure)
        assertEquals(0, dao.putCount)
    }

    @Test
    fun `forecast successful empty fields does not become current weather`() = runTest {
        val dao = FakeWeatherCacheDao()
        val repository = repository(FakeWeatherApi(WeatherResponse(code = 200, weather1 = "晴", wd1 = "0")), dao)

        assertTrue(repository.byAddress(PROVINCE, CITY, force = true).isFailure)
        assertEquals(0, dao.putCount)
    }

    @Test
    fun `incomplete code 200 does not replace valid cache`() = runTest {
        val cachedAt = currentTimeMillis() - 1L
        val validCache = validResponse(temperature = 18.0)
        val dao = FakeWeatherCacheDao(cacheEntity(validCache, cachedAt))
        val repository = repository(FakeWeatherApi(WeatherResponse(code = 200, msg = "缺字段")), dao)

        val weather = repository.byAddress(PROVINCE, CITY, force = true).getOrThrow()

        assertEquals(18.0, weather.temperature)
        assertEquals(WeatherDataSource.STALE_CACHE, weather.source)
        assertEquals(cachedAt, weather.cachedAt)
        assertEquals(0, dao.putCount)
        assertEquals(validCache, WeatherCacheCodec.decode(dao.rows[CACHE_KEY]?.payloadJson ?: ""))
    }

    @Test
    fun `fresh cache and stale fallback retain source and entity time`() = runTest {
        val freshTime = currentTimeMillis()
        val dao = FakeWeatherCacheDao(cacheEntity(validResponse(temperature = 21.0), freshTime))
        val freshRepository = repository(FakeWeatherApi(validResponse(temperature = 30.0)), dao)

        val fresh = freshRepository.byAddress(PROVINCE, CITY).getOrThrow()
        assertEquals(WeatherDataSource.FRESH_CACHE, fresh.source)
        assertEquals(freshTime, fresh.cachedAt)
        assertEquals(21.0, fresh.temperature)

        val staleTime = currentTimeMillis() - 31 * 60 * 1000L
        dao.rows[CACHE_KEY] = cacheEntity(validResponse(temperature = 19.0), staleTime)
        val offlineRepository = repository(
            FakeWeatherApi(error = IllegalStateException("offline")),
            dao
        )
        val stale = offlineRepository.byAddress(PROVINCE, CITY).getOrThrow()
        assertEquals(WeatherDataSource.STALE_CACHE, stale.source)
        assertEquals(staleTime, stale.cachedAt)
        assertEquals(19.0, stale.temperature)
    }

    @Test
    fun `cache put failure still returns fresh network weather`() = runTest {
        val dao = FakeWeatherCacheDao(putError = IllegalStateException("disk full"))
        val repository = repository(FakeWeatherApi(validResponse(temperature = 25.0)), dao)

        val weather = repository.byAddress(PROVINCE, CITY, force = true).getOrThrow()

        assertEquals(25.0, weather.temperature)
        assertEquals(WeatherDataSource.NETWORK, weather.source)
        // 当前来自网络，尚未成功写入缓存，因此没有缓存时间戳。
        assertEquals(null, weather.cachedAt)
        assertEquals(1, dao.putCount)
    }

    @Test
    fun `invalid cached zero does not replace valid network weather`() = runTest {
        val dao = FakeWeatherCacheDao(
            cacheEntity(WeatherResponse(code = 200), testScheduler.currentTime)
        )
        val repository = repository(FakeWeatherApi(validResponse(temperature = 12.0)), dao)

        val weather = repository.byAddress(PROVINCE, CITY).getOrThrow()

        assertEquals(12.0, weather.temperature)
        assertEquals(WeatherDataSource.NETWORK, weather.source)
        assertEquals(1, dao.putCount)
    }

    @Test
    fun `fetch cancellation propagates during controlled network delay`() = runTest {
        val dao = FakeWeatherCacheDao(cacheEntity(validResponse(), 0L))
        val repository = repository(
            FakeWeatherApi(validResponse(), beforeRequest = { delay(1_000L) }),
            dao
        )

        val result = async { repository.byAddress(PROVINCE, CITY) }
        runCurrent()
        result.cancel(CancellationException("test cancellation"))
        assertFailsWith<CancellationException> { result.await() }
        assertEquals(0, dao.putCount)
    }

    @Test
    fun `forecast cancellation propagates`() = runTest {
        val repository = repository(FakeWeatherApi(error = CancellationException("cancelled")))

        assertFailsWith<CancellationException> { repository.forecast(PROVINCE, CITY) }
    }

    @Test
    fun `non finite and extreme temperatures fall back without cache writes`() = runTest {
        listOf(Double.NaN, Double.POSITIVE_INFINITY, -101.0, 71.0).forEach { temperature ->
            val dao = FakeWeatherCacheDao()
            val repository = repository(FakeWeatherApi(validResponse(temperature = temperature)), dao)

            assertTrue(repository.byAddress(PROVINCE, CITY).isFailure)
            assertEquals(0, dao.putCount)
        }
    }

    @Test
    fun `blank condition or city falls back without cache writes`() = runTest {
        listOf(
            validResponse().copy(weather1 = "  "),
            validResponse().copy(name = " ", shi = null)
        ).forEach { response ->
            val dao = FakeWeatherCacheDao()
            val repository = repository(FakeWeatherApi(response), dao)

            assertTrue(repository.byAddress(PROVINCE, CITY).isFailure)
            assertEquals(0, dao.putCount)
        }
    }

    @Test
    fun `rate limited retry cancellation propagates`() = runTest {
        val repository = repository(
            FakeWeatherApi(
                WeatherResponse(code = 400, msg = "请求频次过快", s = 1L),
                validResponse()
            )
        )

        val result = async { repository.byAddress(PROVINCE, CITY) }
        testScheduler.advanceTimeBy(500L)
        result.cancel(CancellationException("cancel rate-limit delay"))
        assertFailsWith<CancellationException> { result.await() }
    }

    private fun repository(api: WeatherApi, dao: FakeWeatherCacheDao = FakeWeatherCacheDao()) = WeatherRepositoryImpl(
        credentials = flowOf(ApiCredentials()),
        cacheDao = dao,
        defaultApiId = "id",
        defaultApiKey = "key",
        apiFactory = { api }
    )

    private fun validResponse(temperature: Double = 20.0) = WeatherResponse(
        code = 200,
        name = CITY,
        weather1 = "晴",
        nowinfo = NowInfo(temperature = temperature)
    )

    private fun cacheEntity(response: WeatherResponse, cachedAt: Long) = WeatherCacheEntity(
        cacheKey = CACHE_KEY,
        payloadJson = WeatherCacheCodec.encode(response),
        cachedAt = cachedAt
    )

    private class FakeWeatherApi(
        private vararg val responses: WeatherResponse,
        private val latLon: LatLonWeatherResponse? = null,
        private val error: Throwable? = null,
        private val beforeRequest: suspend () -> Unit = {}
    ) : WeatherApi {
        private var nextResponse = 0

        override suspend fun queryByIp(id: String, key: String, ip: String?): WeatherResponse = response()

        override suspend fun queryByAddress(
            id: String,
            key: String,
            province: String,
            city: String,
            day: Int?,
            hourType: Int?
        ): WeatherResponse = response()

        override suspend fun queryByLatLon(
            id: String,
            key: String,
            lat: Double,
            lon: Double
        ): LatLonWeatherResponse = latLon ?: error("not used")

        private suspend fun response(): WeatherResponse {
            beforeRequest()
            error?.let { throw it }
            return responses[nextResponse.coerceAtMost(responses.lastIndex)].also {
                nextResponse++
            }
        }
    }

    private class FakeWeatherCacheDao(
        vararg initialRows: WeatherCacheEntity,
        private val putError: Exception? = null,
        private val getError: Exception? = null
    ) : WeatherCacheDao {
        val rows = initialRows.associateBy { it.cacheKey }.toMutableMap()
        var putCount = 0
            private set

        override suspend fun get(key: String): WeatherCacheEntity? {
            getError?.let { throw it }
            return rows[key]
        }

        override suspend fun put(cache: WeatherCacheEntity) {
            putCount++
            putError?.let { throw it }
            rows[cache.cacheKey] = cache
        }

        override suspend fun evict(key: String) {
            rows.remove(key)
        }

        override suspend fun deleteStale(staleBefore: Long) {
            rows.entries.removeAll { it.value.cachedAt < staleBefore }
        }
    }

    companion object {
        private const val PROVINCE = "广东省"
        private const val CITY = "中山市"
        private const val CACHE_KEY = "addr|$PROVINCE|$CITY"
    }
}
