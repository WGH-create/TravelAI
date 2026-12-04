"""结构化行程生成器

把检索到的景点按天编排成可直接落库 / 渲染的 JSON 行程，
与 LLM 生成的 Markdown 文案互为补充：
LLM 负责可读的攻略文案，这里负责确定性、可计算的结构化数据。
"""

import math
from collections import Counter
from datetime import date, timedelta
from typing import Any, Dict, List, Optional

from app.agent.tools.route_tools import (
    RouteOptimizer,
    describe_leg,
    get_road_router,
)
from app.utils.helpers import minutes_to_hhmm

# 每天最多安排几个景点
MAX_SPOTS_PER_DAY = 4
DAY_START_MINUTES = 9 * 60
LUNCH_START = 12 * 60
LUNCH_END = 13 * 60 + 30
DAY_END_MINUTES = 20 * 60

CATEGORY_THEME = {
    "寺庙": "历史人文",
    "历史遗迹": "历史人文",
    "博物馆": "文博探索",
    "公园": "城市绿意",
    "自然风光": "自然风光",
    "海岛": "海岛度假",
    "地标": "城市地标",
    "街区": "街区漫步",
    "购物": "逛街购物",
    "美食": "美食之旅",
    "主题乐园": "亲子乐园",
}


def _ticket_price(spot: Dict[str, Any]) -> int:
    """从 ticket_info 中读取门票价格"""
    info = spot.get("ticket_info")
    if isinstance(info, dict):
        for key in ("price", "adult", "ticket"):
            value = info.get(key)
            if isinstance(value, (int, float)):
                return int(value)
            if isinstance(value, str):
                digits = "".join(ch for ch in value if ch.isdigit())
                if digits:
                    return int(digits)
    if isinstance(info, str):
        digits = "".join(ch for ch in info if ch.isdigit())
        if digits:
            return int(digits)
    return 0


def _distance_km(spot_a: Dict[str, Any], spot_b: Dict[str, Any]) -> float:
    """两点距离"""
    try:
        return RouteOptimizer()._haversine(
            float(spot_a.get("latitude") or 0),
            float(spot_a.get("longitude") or 0),
            float(spot_b.get("latitude") or 0),
            float(spot_b.get("longitude") or 0),
        )
    except (TypeError, ValueError):
        return 0.0


def _transport_text(spot_a: Dict[str, Any], spot_b: Dict[str, Any]) -> str:
    """根据距离给出交通方式建议"""
    distance = _distance_km(spot_a, spot_b)
    if distance <= 0.05:
        return "同区域步行"
    if distance < 1.5:
        return f"步行约 {max(5, int(distance / 5 * 60))} 分钟"
    if distance < 12:
        return f"地铁/打车约 {int(distance / 25 * 60 + 10)} 分钟（{distance:.1f} km）"
    return f"打车约 {int(distance / 35 * 60 + 15)} 分钟（{distance:.1f} km）"


def _travel_minutes(spot_a: Dict[str, Any], spot_b: Dict[str, Any]) -> int:
    distance = _distance_km(spot_a, spot_b)
    if distance < 1.5:
        return max(5, int(distance / 5 * 60))
    return int(distance / 25 * 60 + 10)


def _day_theme(spots: List[Dict[str, Any]]) -> str:
    categories = [spot.get("category") or "" for spot in spots]
    if not categories:
        return "自由活动"
    most_common, _count = Counter(categories).most_common(1)[0]
    return CATEGORY_THEME.get(most_common, most_common or "城市漫游")


def _weather_by_date(weather: Optional[Dict[str, Any]]) -> Dict[str, Dict[str, Any]]:
    mapping: Dict[str, Dict[str, Any]] = {}
    if not weather:
        return mapping
    for forecast in weather.get("forecasts", []):
        if forecast.get("date"):
            mapping[forecast["date"]] = forecast
    return mapping


async def build_structured_plan(
    state: Dict[str, Any],
    spots: List[Dict[str, Any]],
    weather: Optional[Dict[str, Any]],
) -> Dict[str, Any]:
    """构建结构化行程"""
    start_date = state.get("start_date") or (date.today() + timedelta(days=7))
    end_date = state.get("end_date") or (start_date + timedelta(days=2))
    if isinstance(start_date, str) or isinstance(end_date, str):
        from app.utils.helpers import to_date

        start_date = to_date(start_date) or date.today()
        end_date = to_date(end_date) or (start_date + timedelta(days=2))

    total_days = max(1, min((end_date - start_date).days + 1, 15))
    travelers = int(state.get("travelers") or 1)
    budget = int(state.get("budget") or 0)
    destination = state.get("destination") or "目的地"
    style = state.get("travel_style") or "relaxed"

    # 去重 + 过滤无效景点
    cleaned: List[Dict[str, Any]] = []
    seen = set()
    for spot in spots:
        spot_id = str(spot.get("id") or "")
        name = spot.get("name") or ""
        if not name or spot_id in seen:
            continue
        if spot.get("latitude") in (None, "") or spot.get("longitude") in (None, ""):
            # 没有坐标的景点仍可安排，但排序时排在最后
            pass
        seen.add(spot_id)
        cleaned.append(spot)

    cleaned.sort(key=lambda item: float(item.get("rating") or 0), reverse=True)
    limited = cleaned[: total_days * MAX_SPOTS_PER_DAY]

    # 全局最近邻排序，再按天切片
    if len(limited) > 2:
        order = await RouteOptimizer().optimize(
            [
                {
                    "id": spot.get("id"),
                    "lat": float(spot.get("latitude") or 0),
                    "lng": float(spot.get("longitude") or 0),
                    "duration": int(spot.get("recommend_duration") or 120),
                }
                for spot in limited
            ]
        )
        index = {str(spot.get("id")): spot for spot in limited}
        ordered = [index[str(spot_id)] for spot_id in order["optimized_order"] if str(spot_id) in index]
    else:
        ordered = limited

    # 半天以上的大景点（如主题乐园）单独占一天，其余景点均分到剩下的天
    anchors = [
        spot
        for spot in ordered
        if int(spot.get("recommend_duration") or 120) >= 300
    ][:total_days]
    normal_spots = [spot for spot in ordered if spot not in anchors]

    day_groups: List[List[Dict[str, Any]]] = [[] for _ in range(total_days)]
    for index, anchor in enumerate(anchors):
        day_groups[index].append(anchor)

    free_days = [index for index in range(total_days) if not day_groups[index]]
    if not free_days:
        free_days = list(range(total_days))

    if normal_spots:
        base, extra = divmod(len(normal_spots), len(free_days))
        cursor_index = 0
        for position, day_index in enumerate(free_days):
            count = base + (1 if position < extra else 0)
            chunk = normal_spots[cursor_index : cursor_index + count]
            cursor_index += count
            if len(day_groups[day_index]) < MAX_SPOTS_PER_DAY:
                capacity = MAX_SPOTS_PER_DAY - len(day_groups[day_index])
                day_groups[day_index].extend(chunk[:capacity])

    weather_map = _weather_by_date(weather)
    days: List[Dict[str, Any]] = []
    total_cost = 0

    for day_index in range(total_days):
        day_date = start_date + timedelta(days=day_index)
        day_spots = day_groups[day_index]

        out_spots: List[Dict[str, Any]] = []
        cursor = DAY_START_MINUTES
        day_cost = 0
        travel_total = 0

        for position, spot in enumerate(day_spots):
            duration = int(spot.get("recommend_duration") or 120)
            duration = max(60, min(duration, 300))

            if (
                duration <= 180
                and cursor <= LUNCH_START
                and cursor + duration > LUNCH_START + 60
            ):
                cursor = LUNCH_END

            if cursor + duration > DAY_END_MINUTES:
                break

            start_time = minutes_to_hhmm(cursor)
            end_time = minutes_to_hhmm(cursor + duration)
            price = _ticket_price(spot) * travelers

            out_spots.append(
                {
                    "id": str(spot.get("id")),
                    "name": spot.get("name"),
                    "category": spot.get("category"),
                    "address": spot.get("address"),
                    "latitude": float(spot.get("latitude") or 0),
                    "longitude": float(spot.get("longitude") or 0),
                    "rating": float(spot.get("rating") or 0),
                    "start_time": start_time,
                    "end_time": end_time,
                    "duration_minutes": duration,
                    "estimated_cost": price,
                    "notes": (spot.get("description") or "")[:80],
                    "transport_to_next": "",
                }
            )
            day_cost += price
            cursor += duration

            if position + 1 < len(day_spots):
                next_spot = day_spots[position + 1]
                leg = await get_road_router().get_leg(spot, next_spot)
                out_spots[-1]["transport_to_next"] = describe_leg(
                    leg["distance_km"], leg["duration_minutes"], leg["source"]
                )
                move_minutes = int(round(leg["duration_minutes"]))
                travel_total += move_minutes
                cursor += move_minutes

        day_spots_count = len(out_spots)
        theme = _day_theme(day_spots)
        names = "、".join(item["name"] for item in out_spots[:3])

        if out_spots:
            summary = (
                f"今日以「{theme}」为主，依次游览 {names}"
                f"{'等' if day_spots_count > 3 else ''}；"
                f"景点间交通约 {travel_total} 分钟，含餐食与市内交通的日均花费约 "
                f"{day_cost + 150 * travelers + 60 * travelers} 元。"
            )
        else:
            summary = "今日为自由活动，可按状态灵活安排，推荐到老城区散步或体验当地美食。"

        itinerary_cost = day_cost + 150 * travelers + 60 * travelers
        total_cost += itinerary_cost

        forecast = weather_map.get(day_date.isoformat())
        days.append(
            {
                "day_number": day_index + 1,
                "date": day_date.isoformat(),
                "theme": theme,
                "summary": summary,
                "weather_info": forecast,
                "spots": out_spots,
                "estimated_cost": itinerary_cost,
                "travel_minutes": travel_total,
            }
        )

    tips: List[str] = []
    if weather and weather.get("tips"):
        tips.append(weather["tips"])
    if budget and total_cost > budget:
        tips.append(
            f"当前预估总花费约 {total_cost} 元，已超出预算 {budget} 元，"
            "可减少付费景点或选择更高性价比的住宿。"
        )
    elif budget:
        tips.append(f"预估总花费约 {total_cost} 元，在预算 {budget} 元以内。")
    tips.append("热门景点建议提前 1-3 天在官方渠道预约，避免现场排队。")
    tips.append("机票与酒店提前 3-4 周预订通常更划算。")

    return {
        "title": f"{destination}{total_days}日行程",
        "destination": destination,
        "start_date": start_date.isoformat(),
        "end_date": end_date.isoformat(),
        "travelers": travelers,
        "budget": budget,
        "travel_style": style,
        "days": days,
        "total_estimated_cost": total_cost,
        "tips": tips,
        "generated_by": "TravelAI",
    }
