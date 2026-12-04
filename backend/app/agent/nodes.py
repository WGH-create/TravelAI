"""Agent 节点定义"""

import json
import logging
import re
from datetime import date
from typing import Any, Dict, List, Optional

from app.config import get_settings
from app.agent.planner import build_structured_plan
from app.agent.state import AgentState, IntentType, TravelStyle
from app.agent.streaming import (
    emit_stage,
    emit_token,
    has_token_listener,
    paced_chunks,
)
from app.agent.tools.route_tools import RouteOptimizer
from app.agent.tools.weather_tools import WeatherTool
from app.llm.client import get_llm_client
from app.rag.chain import CITY_ALIASES, RAGChain, normalize_city
from app.utils.helpers import to_date, to_int

logger = logging.getLogger(__name__)

INTENT_KEYWORDS = [
    (IntentType.WEATHER_QUERY, ("天气", "下雨", "气温", "温度")),
    (IntentType.BOOKING_QUERY, ("机票", "航班", "酒店", "预订", "订票")),
    (IntentType.TRIP_PLAN, ("规划", "行程", "安排", "几天", "旅行", "旅游", "度假", "去", "玩")),
    (IntentType.BUDGET_QUERY, ("预算", "花费", "多少钱", "费用")),
    (IntentType.TIPS_QUERY, ("攻略", "注意事项", "签证", "电话卡", "交通卡")),
    (IntentType.MODIFY_TRIP, ("修改", "调整", "换一个", "增加", "删除", "改成")),
    (IntentType.SPOT_QUERY, ("景点", "推荐", "好玩", "必去")),
]


def detect_intent(message: str) -> tuple[IntentType, float]:
    """规则意图识别（成本低、可解释，作为 LLM 结果的兜底）"""
    text = message or ""

    # 强规则：出现“去/到/飞 + 地名 + 天数”通常是行程规划
    duration_match = re.search(r"[一二三四五六七八九十两\d]+\s*[天日]", text)
    date_range_match = re.search(
        r"\d{1,2}\s*月\s*\d{1,2}\s*[日号]?.{0,8}\d{1,2}\s*[日号]", text
    )
    travel_match = re.search(r"(去|到|飞|在)[\u4e00-\u9fa5A-Za-z]{2,12}", text)
    if travel_match and (duration_match or date_range_match):
        return IntentType.TRIP_PLAN, 0.85

    for intent, keywords in INTENT_KEYWORDS:
        hits = sum(1 for keyword in keywords if keyword in text)
        if hits:
            confidence = min(0.95, 0.55 + hits * 0.1)
            return intent, round(confidence, 2)
    return IntentType.CHITCHAT, 0.5


MOOD_KEYWORDS = (
    ("失恋", "想被治愈、慢慢放空"),
    ("难过", "想被治愈、慢慢放空"),
    ("心情不好", "想放松、换个环境"),
    ("压力", "想放松、缓解压力"),
    ("焦虑", "想安静、缓解焦虑"),
    ("累", "想休息、慢节奏"),
    ("疲惫", "想休息、慢节奏"),
    ("烦", "想散心、换换空气"),
    ("开心", "轻松、有仪式感"),
    ("庆祝", "轻松、有仪式感"),
    ("生日", "轻松、有仪式感"),
    ("安静", "安静、慢节奏"),
    ("独处", "安静、慢节奏"),
    ("浪漫", "浪漫、适合两个人"),
    ("约会", "浪漫、适合两个人"),
    ("蜜月", "浪漫、适合两个人"),
    ("刺激", "新鲜、刺激"),
    ("冒险", "新鲜、刺激"),
)

INTEREST_KEYWORDS = (
    ("海景", ("看海", "海边", "海岛", "沙滩", "大海", "海景")),
    ("古城", ("古城", "古镇", "老街", "古建筑")),
    ("美食", ("美食", "小吃", "好吃", "吃吃", "夜市")),
    ("自然风光", ("自然", "雪山", "山水", "森林", "湖泊", "爬山")),
    ("拍照", ("拍照", "摄影", "出片", "打卡")),
    ("人文历史", ("历史", "文化", "博物馆", "寺庙", "古迹")),
    ("夜景", ("夜景", "灯光")),
    ("慢生活", ("慢生活", "放空", "散步", "发呆", "安静")),
    ("亲子", ("亲子", "孩子", "小孩", "带娃")),
    ("购物", ("购物", "逛街", "买东西")),
    ("户外", ("徒步", "户外", "探险", "骑行")),
    ("温泉", ("温泉", "泡汤")),
    ("乐园", ("乐园", "迪士尼", "游乐园")),
)


def _recent_conversation_text(history: List[Dict[str, Any]], limit: int = 8) -> str:
    """把最近几轮对话压成可读文本，交给 LLM 继承上下文"""
    lines = []
    for item in (history or [])[-limit:]:
        role = "用户" if item.get("role") == "user" else "助手"
        content = str(item.get("content") or "").strip().replace("\n", " ")
        if content:
            lines.append(f"{role}: {content[:300]}")
    return "\n".join(lines)


def _destination_from_text(text: str) -> Optional[str]:
    lowered = (text or "").lower()
    for alias in sorted(CITY_ALIASES, key=len, reverse=True):
        if alias in text or alias in lowered:
            return normalize_city(alias)
    return None


def _destination_from_conversation(history: List[Dict[str, Any]]) -> Optional[str]:
    """从历史用户消息里继承最近提到的城市，避免补充信息丢目的地"""
    for item in reversed(history or []):
        if item.get("role") != "user":
            continue
        city = _destination_from_text(str(item.get("content") or ""))
        if city:
            return city
    return None


def _mood_from_text(text: str) -> Optional[str]:
    for keyword, mood in MOOD_KEYWORDS:
        if keyword in (text or ""):
            return mood
    return None


def _interests_from_text(text: str) -> List[str]:
    interests: List[str] = []
    for label, keywords in INTEREST_KEYWORDS:
        if any(keyword in (text or "") for keyword in keywords):
            interests.append(label)
    return interests


async def parse_requirements(state: AgentState) -> AgentState:
    """
    节点 1: 解析用户需求
    从自然语言中提取目的地、日期、预算、人数等关键信息
    """
    logger.info("📋 [Node] 解析用户旅行需求")
    emit_stage("解析旅行需求")

    intent, confidence = detect_intent(state.get("user_message", ""))
    state["intent"] = intent
    state["intent_confidence"] = confidence

    llm = get_llm_client()

    prompt = f"""分析用户的旅行需求，提取以下关键信息：
    - destination: 目的地（城市/国家）；只有用户在本句或最近对话中明确提到城市时才填，不要猜
    - start_date: 开始日期 (YYYY-MM-DD)
    - end_date: 结束日期 (YYYY-MM-DD)
    - budget: 预算（整数，人民币）；“两千”“2k”也要能识别
    - travelers: 出行人数
    - travel_style: 旅行风格(relaxed/adventurous/cultural/family/romantic/business/foodie/photography)
    - mood: 用户当前心情或想要的氛围，简短中文，如“想放松”“想被治愈”
    - interests: 用户想看/想体验的内容数组，如 ["海景","古城","美食"]

    最近对话（用于继承目的地和偏好，当前句优先）：
    {_recent_conversation_text(state.get('conversation') or [])}

    当前用户输入: {state['user_message']}

    返回 JSON 格式，只包含提取到的信息，未提及的字段设为 null。"""

    result: Dict[str, Any] = {}
    try:
        response = await llm.agenerate([prompt])
        result = json.loads(
            (response.generations[0][0].text or "{}")
            .strip()
            .removeprefix("```json")
            .removeprefix("```")
            .removesuffix("```")
            .strip()
            or "{}"
        )
    except Exception as exc:  # noqa: BLE001
        logger.warning(f"⚠️ LLM 需求解析失败，使用规则抽取: {exc}")
        from app.llm.client import MockLLMClient

        result = MockLLMClient()._extract_requirements(
            f"用户输入: {state['user_message']}"
        )

    # 更新状态（LLM 没提取到的字段沿用调用方传入的上下文）
    explicit_city = _destination_from_text(state.get("user_message") or "")
    current_interests = _interests_from_text(state.get("user_message") or "")
    if not explicit_city and current_interests:
        # 用户这轮明确提了新的“想看什么”，不要硬套上一轮城市，先重新推荐
        destination = ""
    else:
        destination = normalize_city(result.get("destination")) or state.get("destination")
        if not destination:
            destination = _destination_from_conversation(state.get("conversation") or [])
    state["destination"] = destination
    state["start_date"] = to_date(result.get("start_date")) or state.get("start_date")
    state["end_date"] = to_date(result.get("end_date")) or state.get("end_date")

    budget = to_int(result.get("budget"))
    state["budget"] = budget if budget is not None else state.get("budget")

    travelers = to_int(result.get("travelers"))
    state["travelers"] = travelers or state.get("travelers") or 1

    raw_style = result.get("travel_style")
    if not raw_style:
        existing = state.get("travel_style")
        raw_style = getattr(existing, "value", existing) or "relaxed"

    style = str(raw_style).strip().lower()
    valid_styles = {item.value for item in TravelStyle}
    state["travel_style"] = TravelStyle(
        style if style in valid_styles else "relaxed"
    )

    history_text = " ".join(
        str(item.get("content") or "")
        for item in (state.get("conversation") or [])
        if item.get("role") == "user"
    )
    context_text = f"{state.get('user_message') or ''} {history_text}"
    raw_mood = result.get("mood")
    mood = str(raw_mood).strip() if raw_mood and str(raw_mood).lower() != "null" else ""
    if "想看" in mood or "想玩" in mood:
        mood = ""
    state["mood"] = mood or _mood_from_text(context_text) or state.get("mood")

    raw_interests = result.get("interests")
    interests: List[str] = []
    if isinstance(raw_interests, list):
        interests = [str(item).strip() for item in raw_interests if str(item).strip()]
    elif isinstance(raw_interests, str) and raw_interests.lower() != "null":
        interests = [item.strip() for item in re.split(r"[、,，/ ]", raw_interests) if item.strip()]
    for item in _interests_from_text(context_text) + list(state.get("interests") or []):
        if item not in interests:
            interests.append(item)
    state["interests"] = interests
    state["recommendation_mode"] = False

    if (
        state.get("start_date")
        and state.get("end_date")
        and state["start_date"] > state["end_date"]
    ):
        state["start_date"], state["end_date"] = (
            state["end_date"],
            state["start_date"],
        )

    # 用户没写年份时，LLM 可能按训练数据补成过去年份；自动顺延到未来的同月同日
    message = state.get("user_message") or ""
    if not re.search(r"(?:19|20)\d{2}", message):
        today = date.today()
        for key in ("start_date", "end_date"):
            value = state.get(key)
            guard = 0
            while value and value < today and guard < 4:
                try:
                    value = value.replace(year=value.year + 1)
                except ValueError:  # 2 月 29 日
                    value = value.replace(year=value.year + 1, day=28)
                guard += 1
            state[key] = value

    logger.info(
        f"✅ 需求解析完成: destination={destination}, "
        f"{state.get('start_date')} ~ {state.get('end_date')}, "
        f"budget={state.get('budget')}, travelers={state.get('travelers')}, "
        f"style={state.get('travel_style')}, mood={state.get('mood')}, "
        f"interests={state.get('interests')}"
    )
    return state


CITY_RECOMMENDATIONS: Dict[str, Dict[str, Any]] = {
    "大理": {"daily": 430, "tags": {"古城", "自然风光", "慢生活", "拍照"}, "moods": {"放松", "治愈", "安静"}, "why": "洱海骑行、古城慢逛、看日落，适合放空"},
    "丽江": {"daily": 470, "tags": {"古城", "自然风光", "夜景", "慢生活"}, "moods": {"放松", "治愈", "安静"}, "why": "丽江古城夜景 + 束河安静散步，节奏慢"},
    "三亚": {"daily": 850, "tags": {"海景", "亲子", "户外"}, "moods": {"放松", "仪式感"}, "why": "海岛度假、沙滩和潜水，适合彻底躺平"},
    "厦门": {"daily": 620, "tags": {"海景", "慢生活", "拍照", "美食"}, "moods": {"放松", "治愈", "浪漫"}, "why": "海边散步、老街小吃，城市节奏轻"},
    "青岛": {"daily": 620, "tags": {"海景", "拍照", "慢生活"}, "moods": {"放松", "治愈"}, "why": "看海、老城区散步，夏秋很舒服"},
    "成都": {"daily": 500, "tags": {"美食", "慢生活", "人文历史"}, "moods": {"放松", "治愈"}, "why": "美食密度高，茶馆和街区适合慢逛"},
    "西安": {"daily": 450, "tags": {"人文历史", "美食", "夜景"}, "moods": {"仪式感"}, "why": "历史景点集中，碳水美食多，性价比高"},
    "桂林": {"daily": 500, "tags": {"自然风光", "慢生活", "拍照"}, "moods": {"放松", "治愈"}, "why": "山水和漓江，适合安静看风景"},
    "昆明": {"daily": 480, "tags": {"自然风光", "慢生活"}, "moods": {"放松", "治愈"}, "why": "气候温和，适合作为云南慢游起点"},
    "杭州": {"daily": 600, "tags": {"自然风光", "人文历史", "慢生活"}, "moods": {"放松", "浪漫"}, "why": "西湖和茶山，适合短途放松"},
    "北京": {"daily": 700, "tags": {"人文历史", "夜景"}, "moods": {"仪式感"}, "why": "博物馆和历史遗迹密集，适合人文向"},
    "上海": {"daily": 750, "tags": {"夜景", "购物", "拍照"}, "moods": {"仪式感", "浪漫"}, "why": "城市夜景、展馆和街区，适合都市短游"},
    "东京": {"daily": 1800, "tags": {"购物", "拍照", "乐园", "夜景"}, "moods": {"仪式感"}, "why": "城市体验密集，适合第一次出境"},
    "京都": {"daily": 1700, "tags": {"人文历史", "拍照", "慢生活"}, "moods": {"治愈", "安静"}, "why": "寺庙、庭园和老街，适合慢节奏人文游"},
    "大阪": {"daily": 1650, "tags": {"美食", "乐园", "购物"}, "moods": {"仪式感"}, "why": "美食和乐园集中，适合轻松玩"},
    "曼谷": {"daily": 1100, "tags": {"美食", "人文历史", "夜景"}, "moods": {"仪式感"}, "why": "美食、夜市和寺庙，性价比高"},
}


def _recommend_days(state: AgentState) -> int:
    start = state.get("start_date")
    end = state.get("end_date")
    if start and end:
        try:
            return max(1, min((end - start).days + 1, 10))
        except Exception:  # noqa: BLE001
            pass
    return 3


def _has_recommend_signals(state: AgentState, message: str) -> bool:
    if state.get("budget") or state.get("mood") or state.get("interests"):
        return True
    if re.search(r"\d+\s*[人位]|一个人|两个人|情侣|亲子", message):
        return True
    if re.search(r"[一二三四五六七八九十两\d]+\s*[天日]", message):
        return True
    return state.get("intent") in {
        IntentType.TRIP_PLAN,
        IntentType.SPOT_QUERY,
        IntentType.BUDGET_QUERY,
        IntentType.TIPS_QUERY,
    }


def route_after_parse(state: AgentState) -> str:
    """有明确目的地才排行程；信息不全先推荐或先追问。"""
    if not state.get("destination"):
        if _has_recommend_signals(state, state.get("user_message") or ""):
            return "recommend_destinations"
        return "generate_response"
    return "search_spots"


async def recommend_destinations(state: AgentState) -> AgentState:
    """用户没给目的地时，按预算、人数、心情和偏好先给 3 个方向。"""
    logger.info("🧭 [Node] 信息不全，生成目的地推荐")
    emit_stage("生成目的地推荐")
    state["intent"] = IntentType.RECOMMENDATION
    state["recommendation_mode"] = True
    state["draft_itinerary"] = None
    state["weather_info"] = None
    state["rag_trace"] = None

    budget = to_int(state.get("budget"))
    travelers = to_int(state.get("travelers")) or 1
    days = _recommend_days(state)
    mood = state.get("mood") or ""
    interests = list(state.get("interests") or [])
    style = getattr(state.get("travel_style"), "value", state.get("travel_style")) or "relaxed"

    # 用知识库做一次全库检索，看看用户偏好能命中哪些城市
    retrieved_by_city: Dict[str, List[Dict[str, Any]]] = {}
    try:
        query = " ".join([mood, *interests, style, "旅行 景点"]).strip()
        spots = await RAGChain().search_spots(query=query, top_k=30)
        for spot in spots:
            city = normalize_city(spot.get("city"))
            if city:
                retrieved_by_city.setdefault(city, []).append(spot)
    except Exception as exc:  # noqa: BLE001
        logger.warning("⚠️ 推荐检索失败，使用内置城市库兜底: %s", exc)

    candidates: List[Dict[str, Any]] = []
    city_names = set(CITY_RECOMMENDATIONS) | set(retrieved_by_city)
    for city in city_names:
        meta = CITY_RECOMMENDATIONS.get(
            city,
            {"daily": 600, "tags": set(), "moods": set(), "why": "知识库里的热门城市"},
        )
        city_spots = retrieved_by_city.get(city, [])
        overlap = len(set(interests) & set(meta["tags"]))
        mood_match = any(word in mood for word in meta["moods"]) if mood else False
        rating = (
            sum(float(item.get("rating") or 0) for item in city_spots) / len(city_spots)
            if city_spots else 0
        )
        score = overlap * 5 + (2 if mood_match else 0) + min(len(city_spots), 5) * 0.4 + rating * 0.2
        estimated = int(meta["daily"] * days * travelers)
        feasible = budget is None or estimated <= budget
        score += 3 if feasible else 0
        why = meta["why"]
        if city_spots and city not in CITY_RECOMMENDATIONS:
            why = "知识库热门景点：" + "、".join(
                str(item.get("name")) for item in city_spots[:3] if item.get("name")
            )
        candidates.append(
            {
                "city": city,
                "score": score,
                "estimated": estimated,
                "feasible": feasible,
                "why": why,
            }
        )

    candidates.sort(key=lambda item: item["score"], reverse=True)
    feasible_items = [item for item in candidates if item["feasible"]]
    picks = candidates[:3]

    condition_parts = [f"{travelers} 人"]
    if budget:
        condition_parts.append(f"{budget:,} 元")
    if mood:
        condition_parts.append(mood)
    if interests:
        condition_parts.append("想看" + "、".join(interests))
    condition = " · ".join(condition_parts) or "还没给太多条件"

    lines = [
        f"先按你说的「{condition}」给你 {len(picks)} 个方向。",
        f"下面按 **{days} 天 {max(0, days - 1)} 晚、不含出发地往返大交通** 估算：",
        "",
    ]
    for index, item in enumerate(picks, start=1):
        budget_text = f"预计总花费约 ¥{item['estimated']:,}"
        if travelers > 1:
            budget_text += f"（人均约 ¥{item['estimated'] // travelers:,}）"
        if budget and not item["feasible"]:
            budget_text += f"，比你 {budget:,} 元的预算略高"
        lines.append(f"{index}. **{item['city']}**｜{budget_text}")
        lines.append(f"   {item['why']}。")

    if budget and not feasible_items:
        lines.extend(
            [
                "",
                f"坦白说，{travelers} 人 {budget:,} 元按 {days} 天会偏紧。",
                "建议把天数缩到 2 天、选近一点的城市，或者把预算优先留给住宿和门票；我也可以按“交通先省、住得简单”帮你重算。",
            ]
        )
    else:
        lines.extend(
            [
                "",
                "你更偏向 **看海 / 古城 / 美食 / 自然风光** 哪一种？",
                "或者告诉我从哪个城市出发、想玩几天，我再把预算拆到交通、住宿、门票，直接排详细行程。",
            ]
        )

    state["response"] = "\n".join(lines)
    state["suggested_actions"] = [f"{item['city']} {days} 日游" for item in picks]
    return state


async def search_spots(state: AgentState) -> AgentState:
    """
    节点 2: 搜索景点
    使用 RAG 从知识库中检索相关景点信息
    """
    logger.info(f"🔍 [Node] 搜索景点: {state.get('destination')}")
    emit_stage("检索景点知识库")

    if not state.get("destination"):
        logger.warning("⚠️ 未指定目的地，跳过景点搜索")
        return state

    destination = state["destination"]
    style = getattr(state.get("travel_style"), "value", state.get("travel_style"))

    try:
        from app.services.spot_service import SpotService

        rag = RAGChain()
        service = SpotService()
        cities = _split_destinations(destination)

        unique_spots: Dict[str, Dict[str, Any]] = {}
        for city in cities:
            city_spots = await _search_spots_for_city(rag, service, city, style)
            for spot in city_spots:
                unique_spots.setdefault(_spot_key(spot), spot)
        spots = list(unique_spots.values())

        if spots:
            has_amap = any(
                spot.get("source") == "amap"
                or "高德POI" in (spot.get("tags") or [])
                for spot in spots
            )
            poi_source = "amap" if has_amap else "knowledge_base"
        else:
            poi_source = "none"
            logger.warning("⚠️ 未检索到景点: %s", cities)

        state["retrieved_spots"] = spots
        guides: List[Dict[str, Any]] = []
        unique_guides: Dict[str, Dict[str, Any]] = {}
        for city in cities:
            try:
                city_guides = await rag.search_guides(
                    query=f"{city} 攻略 注意事项",
                    top_k=3,
                    city=city,
                )
                for guide in city_guides:
                    unique_guides.setdefault(_guide_key(guide), guide)
            except Exception as exc:  # noqa: BLE001
                logger.warning("⚠️ %s 攻略检索失败: %s", city, exc)
        guides = list(unique_guides.values())
        state["retrieved_guides"] = guides

        state["rag_trace"] = {
            "query": f"{destination} 热门景点 必去 {style}",
            "city": destination,
            "store": type(rag.vectorstore).__name__,
            "embedding": type(rag.embeddings).__name__,
            "embedding_model": get_settings().EMBEDDING_MODEL,
            "poi_source": poi_source,
            "spot_count": len(spots),
            "spots": [
                {
                    "id": str(spot.get("id")),
                    "name": spot.get("name"),
                    "category": spot.get("category"),
                    "rating": spot.get("rating"),
                    "relevance_score": spot.get("relevance_score"),
                    "source": spot.get("source")
                    or (
                        "amap"
                        if "高德POI" in (spot.get("tags") or [])
                        else "knowledge_base"
                    ),
                }
                for spot in spots[:8]
            ],
            "guide_count": len(guides),
            "guides": [
                {
                    "title": guide.get("title"),
                    "source": guide.get("source"),
                    "snippet": (guide.get("content") or "")[:160],
                }
                for guide in guides[:3]
            ],
        }

        logger.info(f"✅ 找到 {len(spots)} 个相关景点（城市: {cities}）")

    except Exception as exc:  # noqa: BLE001
        logger.error(f"❌ 景点搜索失败: {exc}")
        state["error"] = str(exc)

    return state


def _split_destinations(destination: str) -> List[str]:
    """把“丽江、大理”这类多城市目的地拆开，单城市保持原样。"""
    parts = [part.strip() for part in re.split(r"[、,，/|+]", destination or "") if part.strip()]
    cities: List[str] = []
    for part in parts:
        city = normalize_city(part)
        if city and city not in cities:
            cities.append(city)
    if not cities:
        city = normalize_city(destination)
        if city:
            cities.append(city)
    return cities


def _spot_key(spot: Dict[str, Any]) -> str:
    spot_id = str(spot.get("id") or "")
    return spot_id or f"{spot.get('city') or ''}|{spot.get('name') or ''}"


def _guide_key(guide: Dict[str, Any]) -> str:
    return str(guide.get("id") or guide.get("title") or "")


async def _search_spots_for_city(
    rag: RAGChain,
    service: Any,
    city: str,
    style: str,
) -> List[Dict[str, Any]]:
    """单城市 RAG 优先；向量库为空时查 SQLite，再为空才调用高德。"""
    rag_query = f"{city} 热门景点 必去 {style}"
    spots: List[Dict[str, Any]] = []
    try:
        spots = await rag.search_spots(
            query=rag_query,
            top_k=20,
            filters={"city": city},
        )
    except Exception as exc:  # noqa: BLE001
        logger.warning("⚠️ %s 向量检索失败: %s", city, exc)
    if spots:
        return spots

    db_spots = await service.search_spots(city=city, limit=50)
    if db_spots:
        logger.info("ℹ️ %s 景点库已有 %s 条，写回向量知识库", city, len(db_spots))
        try:
            await rag.add_spots(db_spots)
            spots = await rag.search_spots(
                query=rag_query,
                top_k=20,
                filters={"city": city},
            )
        except Exception as exc:  # noqa: BLE001
            logger.warning("⚠️ %s 景点库回写向量库失败: %s", city, exc)
        return spots or db_spots

    from app.agent.tools.poi_tools import AmapPOITool

    external_spots = await AmapPOITool().search(city=city)
    if not external_spots:
        logger.info("ℹ️ 高德未返回 %s 的可用景点", city)
        return []
    inserted = await service.upsert_spots(external_spots)
    db_spots = await service.search_spots(city=city, limit=50)
    if not db_spots:
        return external_spots
    try:
        await rag.add_spots(db_spots)
        spots = await rag.search_spots(
            query=rag_query,
            top_k=20,
            filters={"city": city},
        )
    except Exception as exc:  # noqa: BLE001
        logger.warning("⚠️ %s 高德结果回写向量库失败: %s", city, exc)
    logger.info("✅ 高德补足 %s 个候选，新增 %s 条并写入知识库", len(external_spots), inserted)
    return spots or db_spots


async def fetch_weather(state: AgentState) -> AgentState:
    """
    节点 3: 获取天气信息
    查询目的地未来天气预报
    """
    logger.info(f"🌤️ [Node] 获取天气信息: {state.get('destination')}")
    emit_stage("查询目的地天气")

    if not state.get("destination"):
        return state

    try:
        destination = state["destination"]
        cities = _split_destinations(destination)
        weather_city = cities[0] if cities else destination
        weather_tool = WeatherTool()
        weather = await weather_tool.get_weather(
            city=weather_city,
            start_date=state.get("start_date"),
            end_date=state.get("end_date"),
        )
        if weather:
            weather["city"] = destination
            if len(cities) > 1:
                weather["weather_city"] = weather_city
                tips = weather.get("tips") or ""
                weather["tips"] = (tips + " " if tips else "") + f"多城市行程，天气数据以{weather_city}为准。"
        state["weather_info"] = weather
        logger.info("✅ 天气信息获取成功")
    except Exception as exc:  # noqa: BLE001
        logger.warning(f"⚠️ 天气获取失败: {exc}")
        state["weather_info"] = None

    return state


async def generate_itinerary(state: AgentState) -> AgentState:
    """
    节点 4: 生成行程
    基于景点和约束条件生成初步行程（LLM 文案 + 结构化编排）
    """
    logger.info("📝 [Node] 生成旅行行程")
    emit_stage("生成每日行程")

    if not state.get("retrieved_spots"):
        logger.warning("⚠️ 无景点数据，无法生成行程")
        state["response"] = (
            f"抱歉，暂时没有找到 {state.get('destination') or '该目的地'} 的景点数据，"
            "可以换一个城市试试，例如东京、京都、大阪、三亚、丽江、大理、曼谷。"
        )
        return state

    llm = get_llm_client()
    style = getattr(state.get("travel_style"), "value", state.get("travel_style"))

    prompt = f"""你是一个专业的旅行规划师。根据以下信息，为用户规划最佳行程：

    目的地: {state.get('destination')}
    出发日期: {state.get('start_date')}
    结束日期: {state.get('end_date')}
    预算: {state.get('budget')} 元
    人数: {state.get('travelers')} 人
    旅行风格: {style}

    热门景点（已按评分排序）:
    {json.dumps(state['retrieved_spots'][:15], ensure_ascii=False, indent=2)}

    旅行攻略参考（来自 RAG 知识库）:
    {json.dumps(state.get('retrieved_guides', [])[:3], ensure_ascii=False, indent=2)}

    天气预报:
    {json.dumps(state.get('weather_info', {}), ensure_ascii=False, indent=2)}

    请生成一份详细的多日行程规划，包含：
    1. 每日主题
    2. 具体景点安排（含时间建议）
    3. 交通方式推荐
    4. 餐饮建议
    5. 注意事项

    行程应考虑：
    - 景点之间的距离（同一区域集中安排）
    - 合理的时间分配（避免过度紧凑）
    - 开放时间限制
    - 用户偏好（{style} 风格）
    - 攻略中的交通、预约、注意事项；攻略未提及的信息不要编造

    返回格式：Markdown 文档"""

    # 结构化编排（确定性，可落库）
    plan = await build_structured_plan(
        state, state["retrieved_spots"], state.get("weather_info")
    )

    text = ""
    streamed_tokens = False
    if has_token_listener() and hasattr(llm, "astream"):
        parts: List[str] = []
        try:
            async for chunk in llm.astream([prompt]):
                if chunk:
                    parts.append(chunk)
                    streamed_tokens = True
                    emit_token(chunk)
            text = "".join(parts)
            if text.strip():
                logger.info("✅ 行程文案流式生成成功")
        except Exception as exc:  # noqa: BLE001
            text = "".join(parts)
            logger.warning(f"⚠️ 行程文案流式生成失败，使用已生成内容兜底: {exc}")

    if not text.strip():
        try:
            response = await llm.agenerate([prompt])
            text = response.generations[0][0].text or ""
            logger.info("✅ 行程文案生成成功")
            if text.strip() and has_token_listener() and not streamed_tokens:
                async for chunk in paced_chunks(text):
                    emit_token(chunk)
        except Exception as exc:  # noqa: BLE001
            logger.warning(f"⚠️ 行程文案生成失败，使用结构化行程兜底: {exc}")

    if not text.strip():
        text = plan_to_markdown(plan)

    state["draft_itinerary"] = {
        "content": text,
        "spots_used": [str(spot.get("id")) for spot in plan_days_spots(plan)[:10]],
        "plan": plan,
    }
    state["response"] = text

    return state


def plan_days_spots(plan: Dict[str, Any]) -> List[Dict[str, Any]]:
    """把 plan 中所有天的景点展平"""
    spots: List[Dict[str, Any]] = []
    for day in plan.get("days", []):
        spots.extend(day.get("spots", []))
    return spots


def plan_to_markdown(plan: Dict[str, Any]) -> str:
    """结构化行程转 Markdown（LLM 不可用时的兜底文案）"""
    lines = [
        f"# {plan['title']}",
        "",
        f"📍 目的地：{plan['destination']}",
        f"📅 日期：{plan['start_date']} ~ {plan['end_date']}",
        f"👥 人数：{plan['travelers']} 人 ｜ 💰 预算：{plan['budget']} 元",
        "",
    ]

    for day in plan.get("days", []):
        weather = day.get("weather_info") or {}
        weather_text = (
            f"（{weather.get('icon', '')}{weather.get('weather', '')} "
            f"{weather.get('temp_low')}~{weather.get('temp_high')}°C）"
            if weather
            else ""
        )
        lines.append(f"## Day {day['day_number']} · {day['date']} {weather_text}")
        lines.append(f"**主题：** {day['theme']}")
        lines.append("")

        if not day.get("spots"):
            lines.append("- 自由活动，推荐老城区漫步与当地美食")
        for spot in day.get("spots", []):
            lines.append(
                f"- **{spot['start_time']}-{spot['end_time']}** {spot['name']}"
                f"（{spot.get('category', '')}，约 {spot['duration_minutes']} 分钟）"
            )
            if spot.get("transport_to_next"):
                lines.append(f"  - 🚕 前往下一站：{spot['transport_to_next']}")
        lines.append("")
        lines.append(f"**今日小结：** {day['summary']}")
        lines.append("")

    if plan.get("tips"):
        lines.append("## 温馨提示")
        for tip in plan["tips"]:
            lines.append(f"- {tip}")

    return "\n".join(lines)


async def optimize_route(state: AgentState) -> AgentState:
    """
    节点 5: 优化路线
    对行程中的景点进行路径优化，减少路程时间
    """
    logger.info("🗺️ [Node] 优化旅行路线")
    emit_stage("优化游览路线")

    draft = state.get("draft_itinerary")
    if not draft:
        return state

    plan = (draft or {}).get("plan")
    if not plan:
        return state

    try:
        optimizer = RouteOptimizer()
        total_distance = 0.0

        for day in plan.get("days", []):
            spots = day.get("spots", [])
            if len(spots) < 2:
                day["route"] = {
                    "total_distance_km": 0,
                    "estimated_time_minutes": sum(
                        int(spot.get("duration_minutes", 120)) for spot in spots
                    ),
                    "segments": [],
                }
                continue

            payload = [
                {
                    "id": spot["id"],
                    "lat": spot.get("latitude"),
                    "lng": spot.get("longitude"),
                    "duration": spot.get("duration_minutes", 120),
                }
                for spot in spots
            ]
            optimized = await optimizer.optimize(payload, real_roads=True)
            total_distance += optimized["total_distance_km"]

            # 段信息回填到 transport_to_next
            by_id = {spot["id"]: spot for spot in spots}
            for segment in optimized.get("segments", []):
                source = by_id.get(segment["from"])
                if source and not source.get("transport_to_next"):
                    source["transport_to_next"] = (
                        f"约 {segment['distance_km']} km / "
                        f"{segment['estimated_time_min']} 分钟"
                    )

            day["route"] = {
                "total_distance_km": optimized["total_distance_km"],
                "estimated_time_minutes": optimized["estimated_time_minutes"],
                "segments": optimized.get("segments", []),
            }

        plan["total_distance_km"] = round(total_distance, 2)
        state["optimized_itinerary"] = plan
        state["draft_itinerary"] = draft
        logger.info(f"✅ 路线优化完成，总距离 {plan['total_distance_km']} km")

    except Exception as exc:  # noqa: BLE001
        logger.warning(f"⚠️ 路线优化失败: {exc}")

    return state


async def generate_response(state: AgentState) -> AgentState:
    """
    节点 6: 生成最终回复
    将行程规划整理成友好的回复格式
    """
    logger.info("💬 [Node] 生成最终回复")
    emit_stage("整理最终回复")

    if state.get("recommendation_mode"):
        if not state.get("suggested_actions"):
            state["suggested_actions"] = ["换个目的地看看", "补充预算和偏好", "直接排行程"]
        return state

    if state.get("error") and not state.get("response"):
        state["response"] = (
            f"抱歉，规划过程中遇到了一些问题：{state['error']}。请稍后重试。"
        )
        return state

    if state.get("intent") == IntentType.CHITCHAT and not state.get("response"):
        state["response"] = (
            "你好，我是 TravelAI 旅行智脑 🧳\n\n"
            "告诉我目的地、日期、人数和预算，我就能帮你生成一份完整的行程，"
            "例如：「我想去日本东京，4 月份，5 天，2 人，预算 2 万」。"
        )
        state["suggested_actions"] = ["东京 5 日游", "三亚亲子游", "丽江大理自由行"]
        return state

    if not state.get("response"):
        plan = (state.get("draft_itinerary") or {}).get("plan")
        state["response"] = (
            plan_to_markdown(plan) if plan else "已经为您准备好了旅行规划，请查看！"
        )

    state["suggested_actions"] = [
        "修改行程安排",
        "调整预算范围",
        "查看机票预订",
        "查看酒店推荐",
        "导出行程PDF",
        "分享给好友",
    ]

    return state


def should_retry(state: AgentState) -> bool:
    """判断是否需要重试"""
    return state.get("error") is not None and state.get("retry_count", 0) < 3


def is_trip_planning_complete(state: AgentState) -> bool:
    """判断行程规划是否完成"""
    return state.get("draft_itinerary") is not None and state.get("response") is not None
