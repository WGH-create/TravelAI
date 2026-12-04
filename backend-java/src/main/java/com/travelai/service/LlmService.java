package com.travelai.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelai.db.TimeUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class LlmService {

    private static final Logger log = LoggerFactory.getLogger(LlmService.class);
    private static final Map<String, String> CITY_ALIASES = Map.ofEntries(
            Map.entry("日本东京", "东京"), Map.entry("东京", "东京"), Map.entry("tokyo", "东京"),
            Map.entry("京都", "京都"), Map.entry("大阪", "大阪"), Map.entry("三亚", "三亚"),
            Map.entry("丽江", "丽江"), Map.entry("大理", "大理"), Map.entry("曼谷", "曼谷"),
            Map.entry("泰国曼谷", "曼谷"), Map.entry("北京", "北京"), Map.entry("上海", "上海"),
            Map.entry("成都", "成都"), Map.entry("西安", "西安"), Map.entry("杭州", "杭州"),
            Map.entry("重庆", "重庆"), Map.entry("厦门", "厦门"), Map.entry("青岛", "青岛"),
            Map.entry("桂林", "桂林"), Map.entry("昆明", "昆明"), Map.entry("新加坡", "新加坡"),
            Map.entry("巴黎", "巴黎")
    );
    private static final Map<String, String> STYLE_KEYWORDS = Map.ofEntries(
            Map.entry("亲子", "family"), Map.entry("家庭", "family"), Map.entry("蜜月", "romantic"),
            Map.entry("情侣", "romantic"), Map.entry("浪漫", "romantic"), Map.entry("商务", "business"),
            Map.entry("美食", "foodie"), Map.entry("摄影", "photography"), Map.entry("文化", "cultural"),
            Map.entry("历史", "cultural"), Map.entry("探险", "adventurous"), Map.entry("徒步", "adventurous"),
            Map.entry("休闲", "relaxed"), Map.entry("度假", "relaxed")
    );
    private static final Pattern NUMBER_DAYS = Pattern.compile("(\\d+)\\s*[天日]");
    private static final Pattern CN_DAYS = Pattern.compile("([一二三四五六七八九十两]+)\\s*[天日]");
    private static final Pattern TRAVELERS = Pattern.compile("(\\d+)\\s*(?:个)?人");
    private static final Pattern BUDGET_WAN = Pattern.compile("预算\\s*(?:大约|大概)?\\s*(\\d+(?:\\.\\d+)?)\\s*万");
    private static final Pattern BUDGET_YUAN = Pattern.compile("预算\\s*(?:大约|大概)?\\s*(\\d+(?:\\.\\d+)?)\\s*(?:元|块)");
    private static final Pattern BUDGET_PLAIN = Pattern.compile("预算\\s*(\\d+)");
    private static final Pattern ISO_RANGE = Pattern.compile(
            "(20\\d{2})-(\\d{1,2})-(\\d{1,2})\\s*(?:到|至|~|—|-)\\s*(20\\d{2})-(\\d{1,2})-(\\d{1,2})");
    private static final Pattern CN_RANGE = Pattern.compile(
            "(?:(\\d{4})\\s*年)?\\s*(\\d{1,2})\\s*月\\s*(\\d{1,2})\\s*[日号]?\\s*(?:到|至|~|—|-)\\s*(?:(\\d{1,2})\\s*月\\s*)?(\\d{1,2})\\s*[日号]");
    private static final Pattern FULL_DATE = Pattern.compile("(20\\d{2})[-/年](\\d{1,2})[-/月](\\d{1,2})");
    private static final Pattern MONTH = Pattern.compile("(\\d{1,2})\\s*月");

    private final Environment environment;
    private final ObjectProvider<ChatClient.Builder> chatClientBuilder;
    private final ObjectMapper mapper = new ObjectMapper();
    private final boolean mock;
    private volatile ChatClient chatClient;

    public LlmService(Environment environment, ObjectProvider<ChatClient.Builder> chatClientBuilder) {
        this.environment = environment;
        this.chatClientBuilder = chatClientBuilder;
        this.mock = Boolean.parseBoolean(environment.getProperty("AI_MOCK", "true"));
    }

    public boolean isMock() {
        return mock || chatClientBuilder.getIfAvailable() == null;
    }

    public String providerName() {
        return isMock() ? "mock" : environment.getProperty("LLM_PROVIDER", "qwen");
    }

    public String generate(String prompt) {
        if (isMock()) {
            return mockGenerate(prompt);
        }
        try {
            ChatClient client = client();
            String text = client.prompt().user(prompt).call().content();
            if (text != null && !text.isBlank()) {
                return text;
            }
        } catch (Exception exception) {
            log.warn("LLM call failed, falling back to mock: {}", exception.getClass().getSimpleName());
        }
        return mockGenerate(prompt);
    }

    private ChatClient client() {
        if (chatClient == null) {
            ChatClient.Builder builder = chatClientBuilder.getIfAvailable();
            if (builder == null) {
                return null;
            }
            chatClient = builder.build();
        }
        return chatClient;
    }

    /**
     * 流式生成。真实模型走 Spring AI Stream，演示模式按行匀速输出。
     * 调用方可以通过 Flux 订阅 token，并聚合最终文本。
     */
    public Flux<String> generateStream(String prompt) {
        if (isMock()) {
            return mockStream(prompt);
        }
        try {
            ChatClient client = client();
            if (client == null) {
                return mockStream(prompt);
            }
            return client.prompt().user(prompt).stream().content()
                    .filter(chunk -> chunk != null && !chunk.isEmpty())
                    .onErrorResume(exception -> {
                        log.warn("LLM stream failed, falling back to mock: {}",
                                exception.getClass().getSimpleName());
                        return mockStream(prompt);
                    });
        } catch (Exception exception) {
            log.warn("LLM stream unavailable, falling back to mock: {}",
                    exception.getClass().getSimpleName());
            return mockStream(prompt);
        }
    }

    private Flux<String> mockStream(String prompt) {
        return Flux.fromIterable(splitForStream(mockGenerate(prompt)))
                .delayElements(Duration.ofMillis(18));
    }

    private static List<String> splitForStream(String text) {
        List<String> chunks = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return chunks;
        }
        String[] lines = text.split("\n", -1);
        for (int index = 0; index < lines.length; index++) {
            String chunk = lines[index] + (index < lines.length - 1 ? "\n" : "");
            if (!chunk.isEmpty()) {
                chunks.add(chunk);
            }
        }
        return chunks.isEmpty() ? List.of(text) : chunks;
    }

    public Map<String, Object> extractRequirements(String message) {
        return extractRequirements(message, List.of());
    }

    public Map<String, Object> extractRequirements(String message, List<Map<String, Object>> history) {
        String recent = recentConversation(history);
        String prompt = """
                分析用户的旅行需求，提取以下关键信息：
                - destination: 目的地（城市/国家）；只有本句或最近对话明确提到城市时才填，不要猜
                - start_date: 开始日期 (YYYY-MM-DD)
                - end_date: 结束日期 (YYYY-MM-DD)
                - budget: 预算（整数，人民币）；“两千”“2k”也要能识别
                - travelers: 出行人数
                - travel_style: 旅行风格(relaxed/adventurous/cultural/family/romantic/business/foodie/photography)
                - mood: 用户当前心情或想要的氛围，简短中文，如“想放松”“想被治愈”
                - interests: 用户想看/想体验的内容数组，如 ["海景","古城","美食"]

                最近对话（用于继承目的地和偏好，当前句优先）：
                %s

                当前用户输入: %s

                返回 JSON 格式，只包含提取到的信息，未提及的字段设为 null。
                """.formatted(recent, message);

        Map<String, Object> parsed = new LinkedHashMap<>();
        if (!isMock()) {
            try {
                parsed = parseJson(generate(prompt));
            } catch (Exception ignored) {
            }
        }
        Map<String, Object> rule = extractRequirementsByRule(message);
        if (parsed.isEmpty()) {
            parsed.putAll(rule);
        } else {
            for (String key : List.of("destination", "start_date", "end_date", "budget", "travelers", "travel_style")) {
                Object value = parsed.get(key);
                if (value == null || String.valueOf(value).isBlank() || "null".equalsIgnoreCase(String.valueOf(value))) {
                    parsed.put(key, rule.get(key));
                }
            }
        }
        if (str(parsed.get("destination")).isBlank()) {
            String fromHistory = extractCityFromHistory(history);
            if (!fromHistory.isBlank()) {
                parsed.put("destination", fromHistory);
            }
        }
        String contextText = message + " " + historyUserText(history);
        if (isBlank(parsed.get("mood"))) {
            parsed.put("mood", extractMood(contextText));
        }
        if (isBlank(parsed.get("interests"))) {
            parsed.put("interests", extractInterests(contextText));
        }
        return parsed;
    }

    public Map<String, Object> extractRequirementsByRule(String message) {
        String text = message == null ? "" : message;
        String destination = extractCity(text);
        int days = extractDays(text);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("destination", destination);
        int[] range = extractDateRange(text);
        if (range != null) {
            LocalDate start = LocalDate.of(range[0], range[1], range[2]);
            LocalDate end = LocalDate.of(range[3], range[4], range[5]);
            result.put("start_date", start.toString());
            result.put("end_date", end.toString());
        } else {
            LocalDate start = extractStartDate(text, days);
            result.put("start_date", start == null ? null : start.toString());
            result.put("end_date", start == null ? null : start.plusDays(days - 1).toString());
        }
        result.put("budget", extractBudget(text));
        result.put("travelers", extractTravelers(text));
        result.put("travel_style", extractStyle(text));
        result.put("mood", extractMood(text));
        result.put("interests", extractInterests(text));
        return result;
    }

    private String recentConversation(List<Map<String, Object>> history) {
        if (history == null || history.isEmpty()) {
            return "（无）";
        }
        List<String> lines = new ArrayList<>();
        int start = Math.max(0, history.size() - 8);
        for (Map<String, Object> item : history.subList(start, history.size())) {
            String content = str(item.get("content")).trim().replace("\n", " ");
            if (content.isEmpty()) continue;
            String role = "user".equals(item.get("role")) ? "用户" : "助手";
            lines.add(role + ": " + content.substring(0, Math.min(300, content.length())));
        }
        return lines.isEmpty() ? "（无）" : String.join("\n", lines);
    }

    private String historyUserText(List<Map<String, Object>> history) {
        if (history == null) return "";
        StringBuilder text = new StringBuilder();
        for (Map<String, Object> item : history) {
            if ("user".equals(item.get("role"))) {
                text.append(str(item.get("content"))).append(' ');
            }
        }
        return text.toString();
    }

    private String extractCityFromHistory(List<Map<String, Object>> history) {
        if (history == null) return "";
        for (int index = history.size() - 1; index >= 0; index--) {
            Map<String, Object> item = history.get(index);
            if (!"user".equals(item.get("role"))) continue;
            String city = extractCity(str(item.get("content")));
            if (city != null && !city.isBlank()) {
                return city;
            }
        }
        return "";
    }

    private String extractMood(String text) {
        List<String[]> moods = List.of(
                new String[]{"失恋", "想被治愈、慢慢放空"},
                new String[]{"难过", "想被治愈、慢慢放空"},
                new String[]{"心情不好", "想放松、换个环境"},
                new String[]{"压力", "想放松、缓解压力"},
                new String[]{"焦虑", "想安静、缓解焦虑"},
                new String[]{"累", "想休息、慢节奏"},
                new String[]{"疲惫", "想休息、慢节奏"},
                new String[]{"烦", "想散心、换换空气"},
                new String[]{"开心", "轻松、有仪式感"},
                new String[]{"庆祝", "轻松、有仪式感"},
                new String[]{"生日", "轻松、有仪式感"},
                new String[]{"安静", "安静、慢节奏"},
                new String[]{"独处", "安静、慢节奏"},
                new String[]{"浪漫", "浪漫、适合两个人"},
                new String[]{"约会", "浪漫、适合两个人"},
                new String[]{"蜜月", "浪漫、适合两个人"},
                new String[]{"刺激", "新鲜、刺激"},
                new String[]{"冒险", "新鲜、刺激"}
        );
        for (String[] item : moods) {
            if (text.contains(item[0])) return item[1];
        }
        return null;
    }

    private List<String> extractInterests(String text) {
        List<String[]> keywordGroups = List.of(
                new String[]{"海景", "看海", "海边", "海岛", "沙滩", "大海", "海景"},
                new String[]{"古城", "古城", "古镇", "老街", "古建筑"},
                new String[]{"美食", "美食", "小吃", "好吃", "吃吃", "夜市"},
                new String[]{"自然风光", "自然", "雪山", "山水", "森林", "湖泊", "爬山"},
                new String[]{"拍照", "拍照", "摄影", "出片", "打卡"},
                new String[]{"人文历史", "历史", "文化", "博物馆", "寺庙", "古迹"},
                new String[]{"夜景", "夜景", "灯光"},
                new String[]{"慢生活", "慢生活", "放空", "散步", "发呆", "安静"},
                new String[]{"亲子", "亲子", "孩子", "小孩", "带娃"},
                new String[]{"购物", "购物", "逛街", "买东西"},
                new String[]{"户外", "徒步", "户外", "探险", "骑行"},
                new String[]{"温泉", "温泉", "泡汤"},
                new String[]{"乐园", "乐园", "迪士尼", "游乐园"}
        );
        List<String> interests = new ArrayList<>();
        for (String[] group : keywordGroups) {
            String label = group[0];
            for (int index = 1; index < group.length; index++) {
                if (text.contains(group[index])) {
                    if (!interests.contains(label)) interests.add(label);
                    break;
                }
            }
        }
        return interests;
    }

    private static boolean isBlank(Object value) {
        return value == null || String.valueOf(value).isBlank() || "null".equalsIgnoreCase(String.valueOf(value));
    }

    private static String str(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private String mockGenerate(String prompt) {
        if (prompt.contains("分析用户的旅行需求")) {
            String message = prompt;
            int marker = prompt.indexOf("用户输入:");
            if (marker >= 0) {
                message = prompt.substring(marker + "用户输入:".length());
            }
            return com.travelai.db.Json.write(extractRequirementsByRule(message));
        }
        if (prompt.contains("专业的旅行规划师") || prompt.contains("行程规划")) {
            return mockItinerary(prompt);
        }
        return "已收到你的需求，我会据此安排行程。";
    }

    private String mockItinerary(String prompt) {
        String destination = "目的地";
        for (String line : prompt.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("目的地:")) {
                destination = trimmed.substring("目的地:".length()).trim();
                if (destination.isBlank()) destination = "目的地";
                break;
            }
        }
        int days = 3;
        Matcher range = Pattern.compile("出发日期: (\\S+)\\s*\\n结束日期: (\\S+)").matcher(prompt);
        if (range.find()) {
            LocalDate start = TimeUtil.toDate(range.group(1));
            LocalDate end = TimeUtil.toDate(range.group(2));
            if (start != null && end != null) {
                days = Math.max(1, (int) (end.toEpochDay() - start.toEpochDay()) + 1);
            }
        }
        Set<String> names = new LinkedHashSet<>();
        Matcher nameMatcher = Pattern.compile("\"name\":\\s*\"([^\"]+)\"").matcher(prompt);
        while (nameMatcher.find()) {
            names.add(nameMatcher.group(1));
        }
        List<String> unique = new ArrayList<>(names);
        StringBuilder output = new StringBuilder("# " + destination + " " + days + " 日行程规划\n\n");
        for (int index = 0; index < days; index++) {
            output.append("## Day ").append(index + 1).append("\n");
            List<String> picks = unique.subList(Math.min(index * 3, unique.size()), Math.min(index * 3 + 3, unique.size()));
            if (picks.isEmpty()) {
                picks = List.of("城市漫步", "当地美食", "自由活动");
            }
            for (String spot : picks) {
                output.append("- 上午/下午游览 **").append(spot).append("**，建议预留 2 小时\n");
            }
            output.append("- 交通：同区域景点建议打车或地铁串联\n")
                    .append("- 餐饮：优先选择当地特色餐馆，人均 80-150 元\n\n");
        }
        output.append("## 温馨提示\n")
                .append("- 出发前确认景点开放时间与是否需要预约\n")
                .append("- 根据天气准备雨具或防晒用品");
        return output.toString();
    }

    private Map<String, Object> parseJson(String text) {
        if (text == null) return new LinkedHashMap<>();
        String cleaned = text.trim()
                .replaceFirst("^```(?:json)?\\s*", "")
                .replaceFirst("\\s*```$", "")
                .trim();
        int start = cleaned.indexOf('{');
        int end = cleaned.lastIndexOf('}');
        if (start >= 0 && end > start) {
            cleaned = cleaned.substring(start, end + 1);
        }
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> parsed = mapper.readValue(cleaned, Map.class);
            return parsed;
        } catch (Exception ignored) {
            return new LinkedHashMap<>();
        }
    }

    public String cityInMessage(String message) {
        return extractCity(message == null ? "" : message);
    }

    public List<String> interestsInMessage(String message) {
        return extractInterests(message == null ? "" : message);
    }

    private String extractCity(String message) {
        String lower = message.toLowerCase();
        for (Map.Entry<String, String> entry : CITY_ALIASES.entrySet()) {
            if (message.contains(entry.getKey()) || lower.contains(entry.getKey())) {
                return entry.getValue();
            }
        }
        Matcher matcher = Pattern.compile("去([\\u4e00-\\u9fa5]{2,8})").matcher(message);
        return matcher.find() ? matcher.group(1) : null;
    }

    private int extractDays(String message) {
        Matcher number = NUMBER_DAYS.matcher(message);
        if (number.find()) {
            return Math.max(1, Math.min(Integer.parseInt(number.group(1)), 20));
        }
        Matcher chinese = CN_DAYS.matcher(message);
        if (chinese.find()) {
            return Math.max(1, Math.min(chineseNumber(chinese.group(1)), 20));
        }
        return 3;
    }

    private static int chineseNumber(String text) {
        Map<Character, Integer> digits = Map.of(
                '一', 1, '二', 2, '两', 2, '三', 3, '四', 4,
                '五', 5, '六', 6, '七', 7, '八', 8, '九', 9);
        if ("十".equals(text)) return 10;
        if (text.contains("十")) {
            int split = text.indexOf('十');
            int tens = split == 0 ? 1 : digits.getOrDefault(text.charAt(0), 1);
            int ones = split + 1 >= text.length() ? 0 : digits.getOrDefault(text.charAt(split + 1), 0);
            return tens * 10 + ones;
        }
        return digits.getOrDefault(text.charAt(0), 3);
    }

    private int extractTravelers(String message) {
        Matcher matcher = TRAVELERS.matcher(message);
        if (matcher.find()) {
            return Math.max(1, Math.min(Integer.parseInt(matcher.group(1)), 50));
        }
        Matcher special = Pattern.compile("(两人|二人|三人|一家三?口|情侣)").matcher(message);
        if (special.find()) {
            return special.group(1).contains("三") ? 3 : 2;
        }
        return 1;
    }

    private Integer extractBudget(String message) {
        Matcher wan = BUDGET_WAN.matcher(message);
        if (wan.find()) {
            return (int) (Double.parseDouble(wan.group(1)) * 10000);
        }
        Matcher yuan = BUDGET_YUAN.matcher(message);
        if (yuan.find()) {
            return (int) Double.parseDouble(yuan.group(1));
        }
        Matcher plain = BUDGET_PLAIN.matcher(message);
        if (plain.find()) {
            return Integer.parseInt(plain.group(1));
        }
        // “1人，两千”“就 2000 块”这类没写“预算”的口语表达
        Matcher chinese = Pattern.compile("([一二三四五六七八九十百千万两]{1,6})(?![人天日个岁月年])").matcher(message);
        if (chinese.find()) {
            int amount = chineseAmount(chinese.group(1));
            if (amount >= 100 && amount <= 1_000_000) {
                return amount;
            }
        }
        Matcher number = Pattern.compile("(?:^|[，,、\\s])(\\d{3,6})(?:\\s*(?:元|块))?(?:$|[，,、\\s])").matcher(message);
        if (number.find()) {
            return Integer.parseInt(number.group(1));
        }
        return null;
    }

    private static int chineseAmount(String text) {
        Map<Character, Integer> digits = Map.of(
                '一', 1, '二', 2, '两', 2, '三', 3, '四', 4,
                '五', 5, '六', 6, '七', 7, '八', 8, '九', 9);
        Map<Character, Integer> units = Map.of('十', 10, '百', 100, '千', 1000, '万', 10000);
        int total = 0;
        int section = 0;
        int number = 0;
        int lastUnit = 0;
        for (char ch : text.toCharArray()) {
            if (digits.containsKey(ch)) {
                number = digits.get(ch);
            } else if (units.containsKey(ch)) {
                int unit = units.get(ch);
                lastUnit = unit;
                if (unit == 10000) {
                    section = (section + number) * unit;
                    total += section;
                    section = 0;
                } else {
                    section += (number == 0 ? 1 : number) * unit;
                }
                number = 0;
            }
        }
        if (number > 0 && lastUnit > 0) {
            int value = number * (lastUnit / 10);
            if (lastUnit == 10000) {
                total += value;
            } else {
                section += value;
            }
        }
        return total + section;
    }

    private String extractStyle(String message) {
        for (Map.Entry<String, String> entry : STYLE_KEYWORDS.entrySet()) {
            if (message.contains(entry.getKey())) {
                return entry.getValue();
            }
        }
        return "relaxed";
    }

    private int[] extractDateRange(String message) {
        Matcher iso = ISO_RANGE.matcher(message);
        if (iso.find()) {
            int[] values = new int[]{
                    Integer.parseInt(iso.group(1)), Integer.parseInt(iso.group(2)), Integer.parseInt(iso.group(3)),
                    Integer.parseInt(iso.group(4)), Integer.parseInt(iso.group(5)), Integer.parseInt(iso.group(6))
            };
            LocalDate start = LocalDate.of(values[0], values[1], values[2]);
            LocalDate end = LocalDate.of(values[3], values[4], values[5]);
            return end.isBefore(start) ? null : values;
        }
        Matcher cn = CN_RANGE.matcher(message);
        if (!cn.find()) {
            return null;
        }
        LocalDate today = LocalDate.now();
        int startYear = cn.group(1) == null ? today.getYear() : Integer.parseInt(cn.group(1));
        int startMonth = Integer.parseInt(cn.group(2));
        int startDay = Integer.parseInt(cn.group(3));
        int endMonth = cn.group(4) == null ? startMonth : Integer.parseInt(cn.group(4));
        int endDay = Integer.parseInt(cn.group(5));
        if (cn.group(1) == null && startMonth < today.getMonthValue()) {
            startYear++;
        }
        try {
            LocalDate start = LocalDate.of(startYear, startMonth, startDay);
            int endYear = endMonth < startMonth ? startYear + 1 : startYear;
            LocalDate end = LocalDate.of(endYear, endMonth, endDay);
            if (end.isBefore(start)) {
                return null;
            }
            return new int[]{start.getYear(), start.getMonthValue(), start.getDayOfMonth(),
                    end.getYear(), end.getMonthValue(), end.getDayOfMonth()};
        } catch (Exception ignored) {
            return null;
        }
    }

    private LocalDate extractStartDate(String message, int days) {
        Matcher full = FULL_DATE.matcher(message);
        if (full.find()) {
            try {
                return LocalDate.of(Integer.parseInt(full.group(1)), Integer.parseInt(full.group(2)),
                        Integer.parseInt(full.group(3)));
            } catch (Exception ignored) {
            }
        }
        Matcher month = MONTH.matcher(message);
        if (month.find()) {
            int value = Integer.parseInt(month.group(1));
            if (value >= 1 && value <= 12) {
                LocalDate today = LocalDate.now();
                int year = value >= today.getMonthValue() ? today.getYear() : today.getYear() + 1;
                return LocalDate.of(year, value, 1);
            }
        }
        if (message.contains("明天")) return LocalDate.now().plusDays(1);
        if (message.contains("下周")) return LocalDate.now().plusDays(7);
        return LocalDate.now().plusDays(7);
    }
}
