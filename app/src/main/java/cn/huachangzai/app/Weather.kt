package cn.huachangzai.app

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.coroutines.coroutineContext

internal val weatherTool = JSONObject(
    """{
        "type": "function",
        "function": {
            "name": "get_weather",
            "description": "查中国城市当前天气和当地今天起7天逐日预报。只用用户明确提到的城市或家人档案里的常住城市，不知道就先问。只回答所问日期，不推测逐小时天气。",
            "parameters": {
                "type": "object",
                "properties": {
                    "city": {"type": "string", "description": "简体中文城市名，如广州、佛山市、香港，不带省份或详细地址"},
                    "province": {"type": "string", "description": "已知的省份，如广东，用于区分重名城市"}
                },
                "required": ["city"],
                "additionalProperties": false
            }
        }
    }"""
)

internal suspend fun getWeather(arguments: JSONObject): String = withContext(Dispatchers.IO) {
    val input = arguments.optString("city").trim()
    val city = input.removeSuffix("市")
    val province = arguments.optString("province").trim().removeSuffix("省").removeSuffix("市")
    val placeName = Regex("[一-鿿]{2,16}")
    if (!city.matches(placeName) || (province.isNotEmpty() && !province.matches(placeName))) {
        return@withContext "需要明确的中文城市名，请问用户想查哪个城市。"
    }
    try {
        // GeoNames indexes 广州 without 市, but 佛山市 and 东莞市 with it.
        val alternative = if (input == city) "${city}市" else city
        val matches = findCities(input, province).ifEmpty { findCities(alternative, province) }
        if (matches.isEmpty()) return@withContext "未找到对应城市，请确认省份和城市名。"
        if (matches.size > 1) return@withContext "有多个同名城市，请先问清楚所在省份。"
        val place = matches.single()
        val latitude = place.getDouble("latitude")
        val longitude = place.getDouble("longitude")
        val forecast = weatherJson(
            "https://api.open-meteo.com/v1/forecast?latitude=$latitude&longitude=$longitude" +
                "&timezone=auto&forecast_days=7&current=temperature_2m,apparent_temperature,weather_code" +
                "&daily=temperature_2m_max,temperature_2m_min,weather_code,precipitation_probability_max"
        )
        val location = listOf(place.optString("admin1"), place.getString("name"))
            .filter { it.isNotBlank() }.distinct().joinToString(" ")
        formatWeather(location, forecast)
    } catch (error: CancellationException) {
        throw error
    } catch (_: SocketTimeoutException) {
        "天气查询超时，暂时查不到，请稍后再试。"
    } catch (_: Exception) {
        "暂时未能获取可靠的天气数据，请稍后再试。"
    }
}

private suspend fun findCities(query: String, province: String): List<JSONObject> {
    val name = URLEncoder.encode(query, "UTF-8")
    val results = weatherJson("https://geocoding-api.open-meteo.com/v1/search?name=$name&count=10&language=zh")
        .optJSONArray("results") ?: return emptyList()
    // Exclude villages and mountains sharing a city's name, e.g. 东莞 in 湛江.
    return List(results.length()) { results.getJSONObject(it) }.filter { place ->
        place.optString("country_code") in setOf("CN", "HK", "MO", "TW") &&
            place.optString("feature_code") in setOf("PPLC", "PPLA", "PPLA2") &&
            place.optString("name").removeSuffix("市") == query.removeSuffix("市") &&
            (province.isEmpty() || place.optString("admin1").startsWith(province) ||
                place.optString("name").removeSuffix("市") == province)
    }
}

private suspend fun weatherJson(address: String): JSONObject {
    coroutineContext.ensureActive()
    val connection = URL(address).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 5_000
        connection.readTimeout = 6_000
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        if (connection.responseCode != 200) throw IOException("天气服务不可用")
        val output = ByteArrayOutputStream()
        connection.inputStream.use { input ->
            val buffer = ByteArray(4096)
            while (true) {
                coroutineContext.ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                if (output.size() + count > 64 * 1024) throw IOException("天气数据过大")
                output.write(buffer, 0, count)
            }
        }
        return JSONObject(output.toString("UTF-8"))
    } finally {
        connection.disconnect()
    }
}

private fun formatWeather(location: String, forecast: JSONObject): String {
    val current = forecast.getJSONObject("current")
    val time = LocalDateTime.parse(current.getString("time"))
    val daily = forecast.getJSONObject("daily")
    val dates = daily.getJSONArray("time")
    val lows = daily.getJSONArray("temperature_2m_min")
    val highs = daily.getJSONArray("temperature_2m_max")
    val codes = daily.getJSONArray("weather_code")
    val rain = daily.getJSONArray("precipitation_probability_max")
    return buildString {
        appendLine("数据来源 Open-Meteo / GeoNames，$location 当地时间 $time，温度单位为摄氏度。")
        append("当前 ${weatherDescription(current.optInt("weather_code", -1))}，${current.getDouble("temperature_2m")}度")
        if (!current.isNull("apparent_temperature")) append("，体感${current.getDouble("apparent_temperature")}度")
        for (index in 0 until dates.length()) {
            val date = LocalDate.parse(dates.getString(index))
            require(date == time.toLocalDate().plusDays(index.toLong()))
            append("\n$date ${weatherDescription(codes.optInt(index, -1))}")
            append("，${lows.getDouble(index)}至${highs.getDouble(index)}度")
            if (!rain.isNull(index)) append("，最高降水概率${rain.getInt(index)}%")
        }
    }
}

// Open-Meteo weather codes: https://open-meteo.com/en/docs
private fun weatherDescription(code: Int) = when (code) {
    0 -> "晴"
    1 -> "大致天晴"
    2 -> "多云"
    3 -> "阴天"
    45, 48 -> "有雾"
    51, 53, 55 -> "毛毛雨"
    56, 57, 66, 67 -> "冻雨"
    61 -> "小雨"
    63 -> "中雨"
    65 -> "大雨"
    71, 73, 75, 77 -> "下雪"
    80, 81 -> "阵雨"
    82 -> "强阵雨"
    85, 86 -> "阵雪"
    95, 97 -> "雷暴"
    96, 99 -> "雷暴伴冰雹"
    else -> "天气状况未知"
}
