package home.briefing.dashboard;

import android.net.Uri;
import android.util.Xml;
import org.json.JSONArray;
import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Pattern;

final class BriefingFeeds {
    private static final String[] CITIES = {"seoul", "incheon", "suwon", "daejeon", "daegu", "gwangju", "busan", "jeju"};
    private static final double[][] COORDINATES = {
        {37.5665,126.9780}, {37.4563,126.7052}, {37.2636,127.0286}, {36.3504,127.3845},
        {35.8714,128.6014}, {35.1595,126.8526}, {35.1796,129.0756}, {33.4996,126.5312},
    };
    private static final String[] TOPICS = {"politics", "economy", "society", "world", "technology", "sports"};
    private static final String[] FEEDS = {"politics", "economy", "society", "international", "industry", "sports"};
    private static final String[] QUERIES = {"국회 OR 정당 OR 청와대", "경제 OR 금융 OR 증시", "경찰 OR 교육 OR 노동",
        "국제 OR 외신 OR 유엔", "인공지능 OR 반도체 OR 과학", "야구 OR 축구 OR 농구 OR 배구"};
    private static final Pattern TECH = Pattern.compile("인공지능|\\bAI\\b|반도체|과학|연구|소프트웨어|로봇|우주|통신|데이터센터|컴퓨터|스마트폰",
        Pattern.CASE_INSENSITIVE);

    static String request(Uri uri) throws Exception {
        Object data = "/api/weather".equals(uri.getPath()) ? weather(uri) : news(uri.getQueryParameter("topic"));
        return new JSONObject().put("data", data).put("updated", System.currentTimeMillis() / 1000).toString();
    }

    private static JSONObject weather(Uri uri) throws Exception {
        String city = uri.getQueryParameter("city");
        int index = city == null ? 0 : indexOf(CITIES, city);
        double lat = COORDINATES[index][0], lon = COORDINATES[index][1];
        if (uri.getQueryParameter("lat") != null) {
            lat = Double.parseDouble(uri.getQueryParameter("lat"));
            lon = Double.parseDouble(uri.getQueryParameter("lon"));
            if (!Double.isFinite(lat) || !Double.isFinite(lon) || Math.abs(lat) > 90 || Math.abs(lon) > 180) {
                throw new IllegalArgumentException("Invalid location");
            }
        }
        Uri url = Uri.parse("https://api.open-meteo.com/v1/forecast").buildUpon()
            .appendQueryParameter("latitude", String.format(Locale.ROOT, "%.2f", lat))
            .appendQueryParameter("longitude", String.format(Locale.ROOT, "%.2f", lon))
            .appendQueryParameter("timezone", "Asia/Seoul")
            .appendQueryParameter("forecast_days", "5")
            .appendQueryParameter("current", "temperature_2m,apparent_temperature,weather_code")
            .appendQueryParameter("hourly", "temperature_2m,precipitation_probability")
            .appendQueryParameter("daily", "weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max")
            .build();
        JSONObject result = new JSONObject(download(url.toString()));
        return new JSONObject().put("current", result.getJSONObject("current"))
            .put("daily", result.getJSONObject("daily")).put("hourly", result.getJSONObject("hourly"));
    }

    private static JSONArray news(String topic) throws Exception {
        int index = indexOf(TOPICS, topic);
        try {
            return readFeed("https://www.yna.co.kr/rss/" + FEEDS[index] + ".xml",
                "www.yna.co.kr", "연합뉴스", "technology".equals(topic) ? TECH : null);
        } catch (Exception unavailable) {
            Uri url = Uri.parse("https://news.google.com/rss/search").buildUpon()
                .appendQueryParameter("hl", "ko").appendQueryParameter("gl", "KR")
                .appendQueryParameter("ceid", "KR:ko").appendQueryParameter("q", QUERIES[index] + " when:3d").build();
            return readFeed(url.toString(), "news.google.com", "", null);
        }
    }

    private static JSONArray readFeed(String url, String host, String publisher, Pattern filter) throws Exception {
        XmlPullParser parser = Xml.newPullParser();
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false);
        parser.setInput(new StringReader(download(url)));
        JSONArray stories = new JSONArray();
        int itemDepth = -1;
        String title = "", link = "", published = "", source = publisher;
        for (int event = parser.getEventType(); event != XmlPullParser.END_DOCUMENT; event = parser.next()) {
            if (event == XmlPullParser.START_TAG && "item".equals(parser.getName())) {
                itemDepth = parser.getDepth();
                title = ""; link = ""; published = ""; source = publisher;
            } else if (event == XmlPullParser.START_TAG && itemDepth >= 0 && parser.getDepth() == itemDepth + 1) {
                switch (parser.getName()) {
                    case "title": title = parser.nextText().trim(); break;
                    case "link": link = parser.nextText().trim(); break;
                    case "pubDate": published = parser.nextText().trim(); break;
                    case "source": if (publisher.isEmpty()) source = parser.nextText().trim(); break;
                    default: break;
                }
            } else if (event == XmlPullParser.END_TAG && parser.getDepth() == itemDepth && "item".equals(parser.getName())) {
                itemDepth = -1;
                Uri article = Uri.parse(link);
                String suffix = " - " + source;
                if (!source.isEmpty() && title.endsWith(suffix)) title = title.substring(0, title.length() - suffix.length());
                if (!title.isEmpty() && "https".equals(article.getScheme()) && host.equals(article.getHost())
                    && (filter == null || filter.matcher(title).find())) {
                    stories.put(new JSONObject().put("title", title).put("source", source)
                        .put("url", link).put("published", published));
                    if (stories.length() == 8) break;
                }
            }
        }
        if (stories.length() == 0) throw new IOException("No matching headlines");
        return stories;
    }

    private static int indexOf(String[] names, String value) {
        for (int i = 0; i < names.length; i++) if (names[i].equals(value)) return i;
        throw new IllegalArgumentException("Unknown preference");
    }

    private static String download(String url) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(7000);
        connection.setReadTimeout(7000);
        connection.setRequestProperty("User-Agent", "TabS4-Briefing/1.0");
        try (InputStream stream = connection.getInputStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = stream.read(buffer)) >= 0) {
                output.write(buffer, 0, count);
                if (output.size() > 2_000_000) throw new IOException("Feed too large");
            }
            return new String(output.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            connection.disconnect();
        }
    }
}
