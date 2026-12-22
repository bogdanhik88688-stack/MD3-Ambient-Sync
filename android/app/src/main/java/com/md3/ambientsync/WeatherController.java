package com.md3.ambientsync;

import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Weather fetcher and cache controller using Open-Meteo API
 * (direct HTTPS when phone has Wi-Fi, or USB/LAN relay via AmbientSyncPC when offline).
 */
public final class WeatherController {
    public static final class CityOption {
        public final String name;
        public final String region;
        public final double lat;
        public final double lon;

        public CityOption(String name, String region, double lat, double lon) {
            this.name = name;
            this.region = region;
            this.lat = lat;
            this.lon = lon;
        }
    }

    public static final class DailyForecast {
        public final String dayLabel;
        public final int weatherCode;
        public final double minC;
        public final double maxC;

        public DailyForecast(String dayLabel, int weatherCode, double minC, double maxC) {
            this.dayLabel = dayLabel;
            this.weatherCode = weatherCode;
            this.minC = minC;
            this.maxC = maxC;
        }
    }

    public static final class WeatherData {
        public final String cityName;
        public final String region;
        public final double tempC;
        public final double feelsLikeC;
        public final int humidityPct;
        public final double windKmh;
        public final int weatherCode;
        public final boolean isDay;
        public final String updatedTime;
        public final boolean loadedFromNetwork;
        public final String sourceTag;
        public final List<DailyForecast> daily;

        public WeatherData(
                String cityName,
                String region,
                double tempC,
                double feelsLikeC,
                int humidityPct,
                double windKmh,
                int weatherCode,
                boolean isDay,
                String updatedTime,
                boolean loadedFromNetwork,
                String sourceTag,
                List<DailyForecast> daily) {
            this.cityName = cityName;
            this.region = region;
            this.tempC = tempC;
            this.feelsLikeC = feelsLikeC;
            this.humidityPct = humidityPct;
            this.windKmh = windKmh;
            this.weatherCode = weatherCode;
            this.isDay = isDay;
            this.updatedTime = updatedTime;
            this.loadedFromNetwork = loadedFromNetwork;
            this.sourceTag = sourceTag;
            this.daily = daily;
        }
    }

    public interface WeatherCallback {
        void onWeatherUpdated(WeatherData data, String errorOrNull);
    }

    public interface SearchCallback {
        void onSearchResults(List<CityOption> results, String errorOrNull);
    }

    public static final CityOption[] PRESET_CITIES = new CityOption[]{
            new CityOption("Москва", "Россия", 55.7558, 37.6173),
            new CityOption("Санкт-Петербург", "Россия", 59.9343, 30.3351),
            new CityOption("Казань", "Татарстан", 55.7961, 49.1064),
            new CityOption("Екатеринбург", "Свердловская обл.", 56.8389, 60.6057),
            new CityOption("Новосибирск", "Сибирь", 55.0084, 82.9357),
            new CityOption("Краснодар", "Кубань", 45.0355, 38.9753),
            new CityOption("Сочи", "Краснодарский край", 43.5855, 39.7231),
            new CityOption("Нижний Новгород", "Поволжье", 56.2965, 43.9361),
            new CityOption("Ростов-на-Дону", "Россия", 47.2357, 39.7015),
            new CityOption("Минск", "Беларусь", 53.9006, 27.5590),
            new CityOption("Алматы", "Казахстан", 43.2220, 76.8512),
            new CityOption("Лондон", "Великобритания", 51.5072, -0.1276)
    };

    private final SharedPreferences prefs;
    private final PcSyncClient pcSyncClient;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private WeatherData latestData;
    private long lastFetchMs = 0L;

    public WeatherController(SharedPreferences prefs, PcSyncClient pcSyncClient) {
        this.prefs = prefs;
        this.pcSyncClient = pcSyncClient;
        loadCached();
    }

    public String getCityName() {
        return prefs.getString("weather_city_name", "Москва");
    }

    public String getCityRegion() {
        return prefs.getString("weather_city_region", "Россия");
    }

    public double getLat() {
        return Double.longBitsToDouble(prefs.getLong("weather_lat_bits", Double.doubleToLongBits(55.7558)));
    }

    public double getLon() {
        return Double.longBitsToDouble(prefs.getLong("weather_lon_bits", Double.doubleToLongBits(37.6173)));
    }

    public WeatherData getLatestData() {
        if (latestData == null) loadCached();
        return latestData;
    }

    public void selectCity(CityOption city, WeatherCallback cb) {
        prefs.edit()
                .putString("weather_city_name", city.name)
                .putString("weather_city_region", city.region)
                .putLong("weather_lat_bits", Double.doubleToLongBits(city.lat))
                .putLong("weather_lon_bits", Double.doubleToLongBits(city.lon))
                .apply();
        lastFetchMs = 0L;
        refreshWeatherAsync(true, cb);
    }

    public void refreshIfStale(WeatherCallback cb) {
        long now = System.currentTimeMillis();
        if (latestData == null || !latestData.loadedFromNetwork || (now - lastFetchMs) > 25 * 60_000L) {
            refreshWeatherAsync(false, cb);
        }
    }

    public void refreshWeatherAsync(final boolean force, final WeatherCallback cb) {
        final long now = System.currentTimeMillis();
        if (!force && (now - lastFetchMs) < 30_000L && latestData != null && latestData.loadedFromNetwork) {
            if (cb != null) mainHandler.post(() -> cb.onWeatherUpdated(latestData, null));
            return;
        }
        final String city = getCityName();
        final String region = getCityRegion();
        final double lat = getLat();
        final double lon = getLon();

        new Thread(() -> {
            String rawJson = null;
            String srcTag = "Онлайн";
            String err = null;

            String directUrl = String.format(Locale.US,
                    "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f"
                            + "&current=temperature_2m,relative_humidity_2m,apparent_temperature,weather_code,wind_speed_10m,is_day"
                            + "&daily=weather_code,temperature_2m_max,temperature_2m_min&timezone=auto&forecast_days=4",
                    lat, lon);
            rawJson = httpGet(directUrl, 3800);

            if (rawJson == null || !rawJson.contains("\"current\"")) {
                // Relay via USB ADB / LAN PC companion when phone Wi-Fi is off
                String pcHost = resolvePcRelayHost();
                if (pcHost != null) {
                    String relayUrl = String.format(Locale.US,
                            "http://%s:18493/weather?lat=%.4f&lon=%.4f", pcHost, lat, lon);
                    String rel = httpGet(relayUrl, 3500);
                    if (rel != null && rel.contains("\"current\"")) {
                        rawJson = rel;
                        srcTag = "Через ПК";
                    }
                }
            }

            if (rawJson != null && rawJson.contains("\"current\"")) {
                WeatherData parsed = parseWeatherJson(city, region, rawJson, true, srcTag);
                if (parsed != null) {
                    latestData = parsed;
                    lastFetchMs = System.currentTimeMillis();
                    prefs.edit()
                            .putString("weather_cached_json", rawJson)
                            .putString("weather_cached_city", city)
                            .putString("weather_cached_time", parsed.updatedTime)
                            .apply();
                    final WeatherData ok = parsed;
                    if (cb != null) mainHandler.post(() -> cb.onWeatherUpdated(ok, null));
                    return;
                }
            }

            err = "Нет сети / связи с сервером погоды";
            if (latestData == null) loadCached();
            final WeatherData fallback = latestData;
            final String finalErr = err;
            if (cb != null) mainHandler.post(() -> cb.onWeatherUpdated(fallback, finalErr));
        }, "WeatherFetchThread").start();
    }

    public void searchCitiesAsync(final String query, final SearchCallback cb) {
        final String clean = query == null ? "" : query.trim();
        new Thread(() -> {
            List<CityOption> list = new ArrayList<>();
            String err = null;
            if (clean.isEmpty()) {
                for (CityOption c : PRESET_CITIES) list.add(c);
                mainHandler.post(() -> cb.onSearchResults(list, null));
                return;
            }
            try {
                String enc = URLEncoder.encode(clean, "UTF-8");
                String raw = httpGet(
                        "https://geocoding-api.open-meteo.com/v1/search?name=" + enc + "&count=10&language=ru&format=json",
                        3500);
                if (raw == null || !raw.contains("\"results\"")) {
                    String pcHost = resolvePcRelayHost();
                    if (pcHost != null) {
                        raw = httpGet("http://" + pcHost + ":18493/geocode?q=" + enc, 3500);
                    }
                }
                if (raw != null && raw.contains("\"results\"")) {
                    JSONObject root = new JSONObject(raw);
                    JSONArray arr = root.optJSONArray("results");
                    if (arr != null) {
                        for (int i = 0; i < arr.length(); i++) {
                            JSONObject o = arr.getJSONObject(i);
                            String name = o.optString("name", "");
                            String country = o.optString("country", "");
                            String admin1 = o.optString("admin1", "");
                            String reg = admin1.isEmpty() ? country : (admin1 + (country.isEmpty() ? "" : ", " + country));
                            double lat = o.optDouble("latitude", 0.0);
                            double lon = o.optDouble("longitude", 0.0);
                            if (!name.isEmpty()) {
                                list.add(new CityOption(name, reg, lat, lon));
                            }
                        }
                    }
                }
            } catch (Exception e) {
                err = e.getMessage();
            }
            // Also include local substring preset matches if online list is small
            String low = clean.toLowerCase(Locale.ROOT);
            for (CityOption p : PRESET_CITIES) {
                if (p.name.toLowerCase(Locale.ROOT).contains(low)) {
                    boolean dup = false;
                    for (CityOption ex : list) {
                        if (ex.name.equalsIgnoreCase(p.name)) { dup = true; break; }
                    }
                    if (!dup) list.add(p);
                }
            }
            final List<CityOption> finalList = list;
            final String finalErr = err;
            mainHandler.post(() -> cb.onSearchResults(finalList, finalErr));
        }, "WeatherGeoThread").start();
    }

    private void loadCached() {
        String raw = prefs.getString("weather_cached_json", "");
        String cachedCity = prefs.getString("weather_cached_city", "");
        String city = getCityName();
        String reg = getCityRegion();
        if (!raw.isEmpty() && cachedCity.equals(city)) {
            WeatherData parsed = parseWeatherJson(city, reg, raw, false, "Кэш");
            if (parsed != null) {
                latestData = parsed;
                return;
            }
        }
        List<DailyForecast> emptyDaily = new ArrayList<>();
        latestData = new WeatherData(city, reg, 0.0, 0.0, 0, 0.0, -1, true,
                "--:--", false, "Офлайн", emptyDaily);
    }

    private WeatherData parseWeatherJson(String city, String reg, String raw, boolean network, String srcTag) {
        try {
            JSONObject root = new JSONObject(raw);
            JSONObject cur = root.optJSONObject("current");
            if (cur == null) return null;
            double temp = cur.optDouble("temperature_2m", 0.0);
            double feels = cur.optDouble("apparent_temperature", temp);
            int hum = cur.optInt("relative_humidity_2m", 0);
            double wind = cur.optDouble("wind_speed_10m", 0.0);
            int code = cur.optInt("weather_code", 0);
            boolean isDay = cur.optInt("is_day", 1) == 1;

            List<DailyForecast> days = new ArrayList<>();
            JSONObject daily = root.optJSONObject("daily");
            if (daily != null) {
                JSONArray times = daily.optJSONArray("time");
                JSONArray codes = daily.optJSONArray("weather_code");
                JSONArray maxs = daily.optJSONArray("temperature_2m_max");
                JSONArray mins = daily.optJSONArray("temperature_2m_min");
                if (times != null && codes != null && maxs != null && mins != null) {
                    int n = Math.min(times.length(), 4);
                    for (int i = 0; i < n; i++) {
                        String dStr = times.optString(i, "");
                        String label = i == 0 ? "Сегодня" : (i == 1 ? "Завтра" : shortDate(dStr));
                        days.add(new DailyForecast(
                                label,
                                codes.optInt(i, 0),
                                mins.optDouble(i, 0.0),
                                maxs.optDouble(i, 0.0)
                        ));
                    }
                }
            }
            String timeStr = network
                    ? new SimpleDateFormat("HH:mm", Locale.US).format(new Date())
                    : prefs.getString("weather_cached_time", "кэш");
            return new WeatherData(city, reg, temp, feels, hum, wind, code, isDay, timeStr, network, srcTag, days);
        } catch (Exception e) {
            return null;
        }
    }

    private static String shortDate(String isoDate) {
        if (isoDate != null && isoDate.length() >= 10) {
            return isoDate.substring(8, 10) + "." + isoDate.substring(5, 7);
        }
        return isoDate;
    }

    private String resolvePcRelayHost() {
        if (httpGet("http://127.0.0.1:18493/ping", 350) != null) {
            return "127.0.0.1";
        }
        if (pcSyncClient != null) {
            String ip = !pcSyncClient.getCustomIp().isEmpty()
                    ? pcSyncClient.getCustomIp()
                    : pcSyncClient.getDiscoveredIp();
            if (ip != null && !ip.isEmpty()) return ip;
        }
        return null;
    }

    private static String httpGet(String urlStr, int timeoutMs) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            conn.setRequestProperty("User-Agent", "MD3AmbientSync/1.8.3");
            if (conn.getResponseCode() != 200) return null;
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    sb.append(line);
                }
            }
            return sb.toString();
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public static String describeWmoCode(int code, boolean isDay) {
        if (code < 0) return "Нажмите Обновить или выберите город";
        if (code == 0) return isDay ? "Ясно" : "Ясная ночь";
        if (code <= 2) return "Малооблачно";
        if (code == 3) return "Пасмурно";
        if (code == 45 || code == 48) return "Туман";
        if (code >= 51 && code <= 57) return "Морось";
        if ((code >= 61 && code <= 67) || (code >= 80 && code <= 82)) return "Дождь";
        if ((code >= 71 && code <= 77) || code == 85 || code == 86) return "Снег";
        if (code >= 95) return "Гроза";
        return "Облачно";
    }

    public static String iconForWmoCode(int code, boolean isDay) {
        if (code < 0) return Md3IconDrawer.KEY_DNS;
        if (code == 0) return isDay ? Md3IconDrawer.KEY_BRIGHTNESS : Md3IconDrawer.KEY_NIGHT;
        if (code <= 3) return Md3IconDrawer.KEY_WEATHER;
        if (code == 45 || code == 48) return Md3IconDrawer.KEY_WEATHER;
        if ((code >= 51 && code <= 67) || (code >= 80 && code <= 82)) return Md3IconDrawer.KEY_WEATHER;
        if ((code >= 71 && code <= 77) || code == 85 || code == 86) return Md3IconDrawer.KEY_SNOW;
        if (code >= 95) return Md3IconDrawer.KEY_SYSTEM;
        return Md3IconDrawer.KEY_WEATHER;
    }

    public static String shortBadgeForWmoCode(int code, boolean isDay) {
        if (code < 0) return "--";
        if (code == 0) return isDay ? "ЯСН" : "НЧ";
        if (code <= 2) return "ОБЛ";
        if (code == 3) return "ПСМ";
        if (code == 45 || code == 48) return "ТМН";
        if ((code >= 51 && code <= 67) || (code >= 80 && code <= 82)) return "ДЖД";
        if ((code >= 71 && code <= 77) || code == 85 || code == 86) return "СНГ";
        if (code >= 95) return "ГРЗ";
        return "ПОГ";
    }
}
