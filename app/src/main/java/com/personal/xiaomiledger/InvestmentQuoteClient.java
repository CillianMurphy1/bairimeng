package com.personal.xiaomiledger;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Configurable SDK-only quote client. Call fetch/sync methods from a background thread. */
final class InvestmentQuoteClient {
    static final String DEFAULT_FUND_API =
            "https://api.fund.eastmoney.com/f10/lsjz?fundCode={code}&pageIndex=1&pageSize=1";
    static final String DEFAULT_GOLD_API =
            "https://api.jdjygold.com/gw2/generic/jrm/h5/m/stdLatestPrice?productSku={code}";

    private static final String PREFS = "investment_api_prefs";
    private static final String FUND_API = "fund_api_template";
    private static final String GOLD_API = "gold_api_template";
    private static final String AUTO_SYNC = "auto_sync_enabled";
    private static final String YUEBAO_AUTO_ACCRUAL = "yuebao_auto_accrual_enabled";
    private static final String LAST_SYNC_TIME = "last_sync_time";
    private static final String LAST_SYNC_SUMMARY = "last_sync_summary";
    private static final String TAG = "InvestmentQuote";
    private static final int TIMEOUT_MS = 8000;
    private static final int MAX_RESPONSE_CHARS = 1024 * 1024;
    private static final int MAX_JSON_DEPTH = 12;
    private static final AtomicBoolean SYNCING = new AtomicBoolean(false);
    private static final String[] FUND_PRICES = {"DWJZ", "dwjz", "gsz", "nav", "price"};
    private static final String[] FUND_CHANGES = {"JZZZL", "gszzl", "changePct"};
    private static final String[] GOLD_PRICES = {"price", "lastPrice", "goldPrice"};
    private static final String[] GOLD_CHANGES = {"changePct", "upAndDownRate"};
    private static final String[] DATE_KEYS = {"FSRQ", "jzrq", "priceDate", "date", "gztime", "time"};
    private static final String[] ENVELOPES = {
            "Data", "resultData", "datas", "result", "quote", "quotes", "LSJZList", "list", "items"
    };
    private static final Pattern CHARSET = Pattern.compile("charset\\s*=\\s*[\"']?([^;\\s\"']+)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern DATE = Pattern.compile("^(\\d{4})[-/](\\d{1,2})[-/](\\d{1,2})(?:$|[ T].*)");

    private InvestmentQuoteClient() {}

    static final class QuoteResult {
        final double price;
        final double dailyChangePct;
        final String priceDate;

        QuoteResult(double price, double dailyChangePct, String priceDate) {
            this.price = price;
            this.dailyChangePct = dailyChangePct;
            this.priceDate = priceDate;
        }
    }

    static final class MoneyFundDay {
        final double tenThousandYield;
        final double sevenDayAnnualizedPct;
        final String priceDate;

        MoneyFundDay(double tenThousandYield, double sevenDayAnnualizedPct, String priceDate) {
            this.tenThousandYield = tenThousandYield;
            this.sevenDayAnnualizedPct = sevenDayAnnualizedPct;
            this.priceDate = priceDate;
        }
    }

    static final class SyncResult {
        final int total;
        final int updated;
        final int failed;
        final String message;

        SyncResult(int total, int updated, int failed, String message) {
            this.total = total;
            this.updated = updated;
            this.failed = failed;
            this.message = message;
        }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static String getFundApiTemplate(Context context) {
        return templateOrDefault(prefs(context).getString(FUND_API, DEFAULT_FUND_API), DEFAULT_FUND_API);
    }

    static void setFundApiTemplate(Context context, String template) {
        prefs(context).edit().putString(FUND_API, templateOrDefault(template, DEFAULT_FUND_API)).apply();
    }

    static String getGoldApiTemplate(Context context) {
        return templateOrDefault(prefs(context).getString(GOLD_API, DEFAULT_GOLD_API), DEFAULT_GOLD_API);
    }

    static void setGoldApiTemplate(Context context, String template) {
        prefs(context).edit().putString(GOLD_API, templateOrDefault(template, DEFAULT_GOLD_API)).apply();
    }

    static void resetDefaultApis(Context context) {
        prefs(context).edit().remove(FUND_API).remove(GOLD_API).apply();
    }

    static boolean isAutoSyncEnabled(Context context) {
        return prefs(context).getBoolean(AUTO_SYNC, true);
    }

    static void setAutoSyncEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(AUTO_SYNC, enabled).apply();
    }

    static boolean isYuebaoAutoAccrualEnabled(Context context) {
        return prefs(context).getBoolean(YUEBAO_AUTO_ACCRUAL, true);
    }

    static void setYuebaoAutoAccrualEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(YUEBAO_AUTO_ACCRUAL, enabled).apply();
    }

    static long getLastSyncTime(Context context) {
        return prefs(context).getLong(LAST_SYNC_TIME, 0L);
    }

    static String getLastSyncSummary(Context context) {
        return prefs(context).getString(LAST_SYNC_SUMMARY, "");
    }

    static QuoteResult fetchFundQuote(Context context, String code) throws Exception {
        Object root = parseJson(request(getFundApiTemplate(context), code, true));
        if (root instanceof JSONObject) {
            Object data = value((JSONObject) root, "Data");
            if (data instanceof JSONObject) {
                JSONObject dataObj = (JSONObject) data;
                if (isMoneyMarketFundData(dataObj)) {
                    throw new IOException("该代码为货币基金，请在余额宝区域配置");
                }
                Object list = value(dataObj, "LSJZList");
                if (list instanceof JSONArray && ((JSONArray) list).length() > 0) {
                    // The default endpoint is newest-first: only its first NAV is current.
                    QuoteResult quote = findQuote(((JSONArray) list).opt(0), true, "", 0);
                    if (quote != null) return quote;
                    throw new IOException("最新基金净值无有效价格");
                }
            }
        }
        QuoteResult quote = findQuote(root, true, "", 0);
        if (quote == null) throw new IOException("基金接口未返回有效价格");
        return quote;
    }

    static List<MoneyFundDay> fetchMoneyFundQuotes(Context context, String code) throws Exception {
        String template = moneyFundTemplate(getFundApiTemplate(context));
        return parseMoneyFundResponse(request(template, code, true));
    }

    static String moneyFundTemplate(String fundTemplate) {
        String tpl = templateOrDefault(fundTemplate, DEFAULT_FUND_API);
        String lower = tpl.toLowerCase(Locale.US);
        if (lower.contains("pagesize=1") && !lower.contains("pagesize=10") && !lower.contains("pagesize=15")) {
            return tpl.replaceFirst("(?i)(?<=pageSize=)1(?=&|$)", "15");
        }
        return tpl;
    }

    static List<MoneyFundDay> parseMoneyFundResponse(String response) throws Exception {
        Object root = parseJson(response);
        Map<String, MoneyFundDay> byDate = new LinkedHashMap<>();
        if (root instanceof JSONObject) {
            Object data = value((JSONObject) root, "Data");
            if (data instanceof JSONObject) {
                JSONObject dataObj = (JSONObject) data;
                Object fundTypeObj = value(dataObj, "FundType");
                Object syTypeObj = value(dataObj, "SYType");
                String fundType = fundTypeObj == null ? "" : String.valueOf(fundTypeObj).trim();
                String syType = syTypeObj == null ? "" : String.valueOf(syTypeObj).trim();
                if (!fundType.isEmpty() && !"005".equals(fundType) && !syType.contains("万份")) {
                    throw new IOException("该基金不是货币市场基金，请核对余额宝基金代码");
                }
                Object listObj = value(dataObj, "LSJZList");
                if (listObj instanceof JSONArray) {
                    JSONArray array = (JSONArray) listObj;
                    for (int i = 0; i < Math.min(array.length(), 30); i++) {
                        Object item = array.opt(i);
                        if (!(item instanceof JSONObject)) continue;
                        MoneyFundDay day = parseMoneyFundItem((JSONObject) item);
                        if (day != null && !byDate.containsKey(day.priceDate)) {
                            byDate.put(day.priceDate, day);
                        }
                    }
                }
            }
        }
        if (byDate.isEmpty() && root instanceof JSONObject) {
            MoneyFundDay fallback = parseMoneyFundItem((JSONObject) root);
            if (fallback != null) {
                byDate.put(fallback.priceDate, fallback);
            }
        }
        if (byDate.isEmpty()) {
            throw new IOException("货币基金接口未返回有效万份收益");
        }
        List<MoneyFundDay> ordered = new ArrayList<>(byDate.values());
        Collections.sort(ordered, Comparator.comparing(d -> d.priceDate));
        return ordered;
    }

    private static MoneyFundDay parseMoneyFundItem(JSONObject item) {
        String date = dateOf(item, "");
        if (date == null || !date.matches("\\d{4}-\\d{2}-\\d{2}")) {
            return null;
        }
        double yieldPer10k = firstNumber(item, new String[]{"DWJZ", "dwjz", "tenThousandYield", "wfsy"}, true);
        if (!Double.isFinite(yieldPer10k) || yieldPer10k <= 0 || yieldPer10k > 50.0) {
            return null;
        }
        double annualPct = firstNumber(item, new String[]{"LJJZ", "ljjz", "sevenDayAnnualized", "qrnh"}, false);
        if (!Double.isFinite(annualPct) || annualPct < 0 || annualPct > 100.0) {
            annualPct = 0.0;
        }
        return new MoneyFundDay(yieldPer10k, annualPct, date);
    }

    private static boolean isMoneyMarketFundData(JSONObject dataObj) {
        Object fundTypeObj = value(dataObj, "FundType");
        Object syTypeObj = value(dataObj, "SYType");
        String fundType = fundTypeObj == null ? "" : String.valueOf(fundTypeObj).trim();
        String syType = syTypeObj == null ? "" : String.valueOf(syTypeObj).trim();
        return "005".equals(fundType) || syType.contains("万份");
    }

    static QuoteResult fetchGoldQuote(Context context, String code) throws Exception {
        Object root = parseJson(request(getGoldApiTemplate(context), code, false));
        if (root instanceof JSONObject) {
            Object result = value((JSONObject) root, "resultData");
            if (result instanceof JSONObject) {
                Object data = value((JSONObject) result, "datas");
                QuoteResult quote = findQuote(data, false, dateOf((JSONObject) result, ""), 0);
                if (quote != null) return quote;
            }
        }
        QuoteResult quote = findQuote(root, false, "", 0);
        if (quote == null) throw new IOException("黄金接口未返回有效价格");
        return quote;
    }

    static SyncResult syncAll(Context context) {
        if (!SYNCING.compareAndSet(false, true)) {
            return new SyncResult(0, 0, 0, "已有行情同步正在进行");
        }
        try {
            return performSync(context.getApplicationContext());
        } finally {
            SYNCING.set(false);
        }
    }

    private static SyncResult performSync(Context context) {
        int total = 0;
        int updated = 0;
        int failed = 0;
        long yuebaoAddedCents = 0L;
        int yuebaoSettledDays = 0;
        String firstFailure = "";
        String storeFailure = "";
        try (TransactionStore store = new TransactionStore(context)) {
            List<InvestmentHolding> holdings = store.allInvestments();
            total = holdings.size();
            for (InvestmentHolding holding : holdings) {
                try {
                    if (holding == null) throw new IOException("持仓不存在");
                    if ("yuebao".equals(holding.assetType)) {
                        List<MoneyFundDay> days = fetchMoneyFundQuotes(context, holding.code);
                        boolean autoCredit = isYuebaoAutoAccrualEnabled(context);
                        TransactionStore.YuebaoSyncResult yRes = store.applyYuebaoYieldEntries(
                                holding.id, holding.code, days, autoCredit, System.currentTimeMillis());
                        if (yRes.updated) {
                            updated++;
                            yuebaoAddedCents += yRes.addedCents;
                            yuebaoSettledDays += yRes.settledDays;
                            if (yRes.addedCents > 0) {
                                store.logAutoRecord("saved", "余额宝",
                                        holding.name + "(" + holding.code + ") " + yRes.latestDate,
                                        "余额宝收益自动刷新（" + yRes.settledDays + "日）入账至支付宝余额",
                                        yRes.addedCents, yRes.lastTransactionId,
                                        TransactionStore.ALIPAY_BALANCE_ACCOUNT,
                                        "yuebao:sync:" + holding.code + ":" + yRes.latestDate);
                            }
                        }
                        continue;
                    }
                    QuoteResult quote;
                    if ("fund".equals(holding.assetType)) {
                        quote = fetchFundQuote(context, holding.code);
                    } else if ("gold".equals(holding.assetType)) {
                        quote = fetchGoldQuote(context, holding.code);
                    } else {
                        throw new IOException("不支持的持仓类型");
                    }
                    if (!Double.isFinite(quote.price) || quote.price <= 0) {
                        throw new IOException("行情价格必须大于零");
                    }
                    if (store.updateInvestmentQuote(holding.id, holding.code, quote.price, quote.dailyChangePct,
                            quote.priceDate, System.currentTimeMillis())) {
                        updated++;
                    }
                } catch (Exception e) {
                    failed++;
                    if (firstFailure.isEmpty()) {
                        String label = holding == null ? "" : cleanLabel(holding.name, holding.code);
                        firstFailure = label + (label.isEmpty() ? "" : "：") + errorMessage(e);
                    }
                    Log.w(TAG, "Quote failed for holding " + (holding == null ? "null" : holding.id), e);
                }
            }
        } catch (Exception e) {
            failed = Math.max(failed, total - updated);
            storeFailure = errorMessage(e);
            Log.w(TAG, "Investment store unavailable during sync", e);
        }
        String message;
        if (!storeFailure.isEmpty()) {
            message = "行情同步未完成：" + storeFailure + "（更新 " + updated + "/" + total + "）";
        } else if (total == 0) {
            message = "暂无投资持仓";
        } else {
            message = "行情同步：更新 " + updated + "/" + total + "，失败 " + failed;
            if (yuebaoAddedCents > 0) {
                message += " · 余额宝收益 +¥" + PaymentParser.formatMoney(yuebaoAddedCents)
                        + (yuebaoSettledDays > 1 ? "（" + yuebaoSettledDays + "天）" : "");
            }
            if (!firstFailure.isEmpty()) message += "；" + firstFailure;
        }
        // Record completion time even for a partial failure; existing quotes remain untouched on errors.
        try {
            prefs(context).edit().putLong(LAST_SYNC_TIME, System.currentTimeMillis())
                    .putString(LAST_SYNC_SUMMARY, message).apply();
        } catch (RuntimeException e) {
            Log.w(TAG, "Could not save sync summary", e);
        }
        try {
            LedgerWidgetProvider.updateAllWidgets(context);
        } catch (RuntimeException e) {
            Log.w(TAG, "Could not refresh investment widgets", e);
        }
        return new SyncResult(total, updated, failed, message);
    }

    private static String request(String template, String code, boolean fund) throws Exception {
        if (code == null || code.trim().isEmpty()) throw new IOException("投资代码为空");
        String encoded = URLEncoder.encode(code.trim(), StandardCharsets.UTF_8.name()).replace("+", "%20");
        URL url = new URL(template.replace("{code}", encoded));
        if (!"https".equalsIgnoreCase(url.getProtocol())) {
            throw new IOException("接口地址必须使用 HTTPS（Android 默认禁止明文 HTTP）");
        }
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        try {
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setUseCaches(false);
            connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) XiaomiLedger/0.5.0");
            connection.setRequestProperty("Accept", "application/json, text/javascript, */*");
            if (fund) connection.setRequestProperty("Referer", "https://fundf10.eastmoney.com/");
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) throw new IOException("接口 HTTP " + status);
            Charset charset = StandardCharsets.UTF_8;
            String contentType = connection.getContentType();
            if (contentType != null) {
                Matcher match = CHARSET.matcher(contentType);
                if (match.find()) {
                    try { charset = Charset.forName(match.group(1)); }
                    catch (IllegalArgumentException ignored) {}
                }
            }
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream(), charset))) {
                StringBuilder body = new StringBuilder();
                char[] buffer = new char[4096];
                int length;
                while ((length = reader.read(buffer)) != -1) {
                    if (body.length() + length > MAX_RESPONSE_CHARS) throw new IOException("行情响应过大");
                    body.append(buffer, 0, length);
                }
                return body.toString();
            }
        } finally {
            connection.disconnect();
        }
    }

    private static Object parseJson(String response) throws Exception {
        String text = response.trim();
        if (text.startsWith("\uFEFF")) text = text.substring(1).trim();
        if (!(text.startsWith("{") || text.startsWith("["))) {
            int start = text.indexOf('(');
            int end = text.lastIndexOf(')');
            if (start <= 0 || end <= start
                    || !text.substring(0, start).trim().matches("[A-Za-z_$][A-Za-z0-9_$.]*")) {
                throw new IOException("接口响应不是 JSON 或 JSONP");
            }
            String suffix = text.substring(end + 1).trim();
            if (!suffix.isEmpty() && !";".equals(suffix)) throw new IOException("无效 JSONP 响应");
            text = text.substring(start + 1, end).trim();
        }
        Object root = new JSONTokener(text).nextValue();
        if (!(root instanceof JSONObject) && !(root instanceof JSONArray)) {
            throw new IOException("接口响应不是 JSON 对象或数组");
        }
        return root;
    }

    /** Read a quote together with its own percent/date, including common custom-API envelopes. */
    private static QuoteResult findQuote(Object node, boolean fund, String inheritedDate, int depth) throws Exception {
        if (node == null || node == JSONObject.NULL || depth > MAX_JSON_DEPTH) return null;
        if (node instanceof JSONArray) {
            JSONArray array = (JSONArray) node;
            for (int i = 0; i < Math.min(array.length(), 200); i++) {
                QuoteResult quote = findQuote(array.opt(i), fund, inheritedDate, depth + 1);
                if (quote != null) return quote;
            }
            return null;
        }
        if (node instanceof String) {
            String nested = ((String) node).trim();
            if (nested.startsWith("{") || nested.startsWith("[")) {
                Object parsed;
                try { parsed = parseJson(nested); }
                catch (Exception ignored) { return null; }
                return findQuote(parsed, fund, inheritedDate, depth + 1);
            }
            return null;
        }
        if (!(node instanceof JSONObject)) return null;
        JSONObject object = (JSONObject) node;
        String date = dateOf(object, inheritedDate);
        double price = firstNumber(object, fund ? FUND_PRICES : GOLD_PRICES, true);
        if (Double.isFinite(price) && price > 0) {
            double change = firstNumber(object, fund ? FUND_CHANGES : GOLD_CHANGES, false);
            return new QuoteResult(price, Double.isFinite(change) ? change : 0.0, date);
        }
        for (String envelope : ENVELOPES) {
            QuoteResult quote = findQuote(value(object, envelope), fund, date, depth + 1);
            if (quote != null) return quote;
        }
        Iterator<String> keys = object.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            boolean knownEnvelope = false;
            for (String envelope : ENVELOPES) if (envelope.equalsIgnoreCase(key)) knownEnvelope = true;
            if (knownEnvelope) continue;
            QuoteResult quote = findQuote(object.opt(key), fund, date, depth + 1);
            if (quote != null) return quote;
        }
        return null;
    }

    private static Object value(JSONObject object, String key) {
        Object direct = object.opt(key);
        if (direct != null && direct != JSONObject.NULL) return direct;
        Iterator<String> keys = object.keys();
        while (keys.hasNext()) {
            String candidate = keys.next();
            if (candidate.equalsIgnoreCase(key)) {
                Object found = object.opt(candidate);
                if (found != null && found != JSONObject.NULL) return found;
            }
        }
        return null;
    }

    private static double firstNumber(JSONObject object, String[] keys, boolean positive) {
        for (String key : keys) {
            Object raw = value(object, key);
            if (raw == null || raw == JSONObject.NULL) continue;
            try {
                String text = String.valueOf(raw).trim().replace(",", "").replace("%", "")
                        .replace("％", "").replace("\u2212", "-");
                double number = Double.parseDouble(text);
                if (Double.isFinite(number) && (!positive || number > 0)) return number;
            } catch (NumberFormatException ignored) {}
        }
        return Double.NaN;
    }

    private static String dateOf(JSONObject object, String fallback) {
        for (String key : DATE_KEYS) {
            Object raw = value(object, key);
            if (raw == null || raw == JSONObject.NULL) continue;
            String text = String.valueOf(raw).trim();
            Matcher match = DATE.matcher(text);
            if (match.matches()) {
                return String.format(Locale.CHINA, "%s-%02d-%02d", match.group(1),
                        Integer.parseInt(match.group(2)), Integer.parseInt(match.group(3)));
            }
            if (text.matches("\\d{8}")) {
                return text.substring(0, 4) + "-" + text.substring(4, 6) + "-" + text.substring(6, 8);
            }
            try {
                double timestamp = Double.parseDouble(text);
                if (!Double.isFinite(timestamp) || timestamp < 1000000000L) continue;
                long millis = (long) (timestamp < 100000000000L ? timestamp * 1000L : timestamp);
                return new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(new Date(millis));
            } catch (NumberFormatException ignored) {}
        }
        // Unknown quote dates stay unknown; updatedAt separately records the fetch time.
        return fallback == null ? "" : fallback;
    }

    private static String templateOrDefault(String template, String fallback) {
        return template == null || template.trim().isEmpty() ? fallback : template.trim();
    }

    private static String cleanLabel(String name, String code) {
        String label = name == null || name.trim().isEmpty() ? code : name;
        if (label == null) return "";
        label = label.replaceAll("\\s+", " ").trim();
        return label.length() > 32 ? label.substring(0, 32) : label;
    }

    private static String errorMessage(Exception error) {
        String message = error.getMessage();
        if (message == null || message.trim().isEmpty()) return error.getClass().getSimpleName();
        message = message.replaceAll("\\s+", " ").trim();
        return message.length() > 100 ? message.substring(0, 100) : message;
    }
}
