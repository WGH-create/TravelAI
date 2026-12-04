"""路线规划工具

距离与耗时来源：
1. OSRM 公共路由服务（真实道路网络，全球覆盖，无需 API Key）
2. Haversine 球面距离估算（网络异常或坐标缺失时兜底）

说明：OSRM 返回的是自由流驾车时间，不含实时路况；1.5 km 以内按步行估算。
"""

import asyncio
import logging
import math
import time
from typing import Any, Dict, List, Optional, Tuple

import httpx

logger = logging.getLogger(__name__)

OSRM_BASE = "https://router.project-osrm.org"
WALK_THRESHOLD_KM = 1.5
WALK_SPEED_KMH = 5.0
FALLBACK_SPEED_KMH = 30.0

_LEG_CACHE: Dict[Tuple, Tuple[float, Dict[str, Any]]] = {}
_CACHE_TTL_SECONDS = 30 * 60


def _haversine(lat1: float, lng1: float, lat2: float, lng2: float) -> float:
    """计算两点之间的球面距离（km）"""
    radius = 6371
    lat1_rad = math.radians(float(lat1))
    lat2_rad = math.radians(float(lat2))
    delta_lat = math.radians(float(lat2) - float(lat1))
    delta_lng = math.radians(float(lng2) - float(lng1))
    a = (
        math.sin(delta_lat / 2) ** 2
        + math.cos(lat1_rad) * math.cos(lat2_rad) * math.sin(delta_lng / 2) ** 2
    )
    c = 2 * math.atan2(math.sqrt(a), math.sqrt(1 - a))
    return radius * c


def _point(spot: Dict[str, Any]) -> Optional[Tuple[float, float]]:
    lat = spot.get("latitude", spot.get("lat"))
    lng = spot.get("longitude", spot.get("lng"))
    if lat is None or lng is None:
        return None
    try:
        return float(lat), float(lng)
    except (TypeError, ValueError):
        return None


def describe_leg(distance_km: float, duration_minutes: float, source: str = "") -> str:
    """把距离/耗时转成给用户看的交通建议"""
    if source == "walk" or distance_km < WALK_THRESHOLD_KM:
        walk_minutes = max(5, int(round(distance_km / WALK_SPEED_KMH * 60)))
        return f"步行约 {walk_minutes} 分钟"
    return f"打车约 {max(5, int(round(duration_minutes)))} 分钟（{distance_km:.1f} km）"


class RoadRouter:
    """真实道路距离/耗时查询（OSRM）"""

    async def get_leg(self, spot_a: Dict[str, Any], spot_b: Dict[str, Any]) -> Dict[str, Any]:
        point_a = _point(spot_a)
        point_b = _point(spot_b)
        straight = (
            _haversine(point_a[0], point_a[1], point_b[0], point_b[1])
            if point_a and point_b
            else 0.0
        )

        if not point_a or not point_b:
            return {
                "distance_km": 0.0,
                "duration_minutes": 10.0,
                "source": "unknown",
            }

        # 近距离直接步行，不必请求路由服务
        if straight < WALK_THRESHOLD_KM:
            return {
                "distance_km": round(straight, 2),
                "duration_minutes": max(5.0, straight / WALK_SPEED_KMH * 60),
                "source": "walk",
            }

        cache_key = (
            round(point_a[0], 4),
            round(point_a[1], 4),
            round(point_b[0], 4),
            round(point_b[1], 4),
        )
        cached = _LEG_CACHE.get(cache_key)
        if cached and time.time() - cached[0] < _CACHE_TTL_SECONDS:
            return cached[1]

        url = (
            f"{OSRM_BASE}/route/v1/driving/"
            f"{point_a[1]:.5f},{point_a[0]:.5f};{point_b[1]:.5f},{point_b[0]:.5f}"
        )
        try:
            async with httpx.AsyncClient(timeout=15) as client:
                response = await client.get(
                    url, params={"overview": "false"}, headers={"User-Agent": "TravelAI/1.0"}
                )
                response.raise_for_status()
                data = response.json()
            route = (data.get("routes") or [{}])[0]
            distance_km = float(route.get("distance") or 0) / 1000
            duration_minutes = float(route.get("duration") or 0) / 60
            if distance_km > 0 and duration_minutes > 0:
                result = {
                    "distance_km": round(distance_km, 2),
                    "duration_minutes": round(duration_minutes, 1),
                    "source": "osrm",
                }
                _LEG_CACHE[cache_key] = (time.time(), result)
                return result
        except Exception as exc:  # noqa: BLE001
            logger.warning(f"⚠️ OSRM 路线查询失败，使用直线估算: {exc}")

        result = {
            "distance_km": round(straight * 1.15, 2),
            "duration_minutes": round(straight * 1.15 / FALLBACK_SPEED_KMH * 60 + 10, 1),
            "source": "haversine",
        }
        _LEG_CACHE[cache_key] = (time.time(), result)
        return result


_ROUTER: Optional[RoadRouter] = None


def get_road_router() -> RoadRouter:
    global _ROUTER
    if _ROUTER is None:
        _ROUTER = RoadRouter()
    return _ROUTER


class RouteOptimizer:
    """路线优化工具：最近邻贪心 + 真实道路耗时"""

    def _distance(self, spot_a: Dict[str, Any], spot_b: Dict[str, Any]) -> float:
        point_a = _point(spot_a)
        point_b = _point(spot_b)
        if not point_a or not point_b:
            return 0.0
        return _haversine(point_a[0], point_a[1], point_b[0], point_b[1])

    async def optimize(
        self,
        spots: List[Dict[str, Any]],
        start_location: Optional[str] = None,
        optimization_goal: str = "time",  # time / distance / balanced
        real_roads: bool = False,
    ) -> Dict[str, Any]:
        """优化景点游览路线"""
        logger.info(f"🗺️ 优化路线，共 {len(spots)} 个景点")

        if len(spots) <= 2:
            legs = []
            if len(spots) == 2 and real_roads:
                legs.append(await get_road_router().get_leg(spots[0], spots[1]))
            return {
                "optimized_order": [spot["id"] for spot in spots],
                "total_distance_km": round(sum(leg["distance_km"] for leg in legs), 2),
                "estimated_time_minutes": sum(
                    int(spot.get("duration", 120)) for spot in spots
                )
                + int(sum(leg["duration_minutes"] for leg in legs)),
                "segments": [
                    {
                        "from": spots[0]["id"],
                        "to": spots[1]["id"],
                        "distance_km": legs[0]["distance_km"],
                        "estimated_time_min": int(round(legs[0]["duration_minutes"])),
                        "source": legs[0]["source"],
                    }
                ]
                if legs
                else [],
            }

        n = len(spots)
        distance_matrix = [[0.0] * n for _ in range(n)]

        for i in range(n):
            for j in range(n):
                if i != j:
                    distance_matrix[i][j] = self._distance(spots[i], spots[j])

        # 最近邻贪心
        visited = [False] * n
        route = [0]
        visited[0] = True
        current = 0

        for _ in range(n - 1):
            nearest = -1
            min_dist = float("inf")
            for j in range(n):
                if not visited[j] and distance_matrix[current][j] < min_dist:
                    nearest = j
                    min_dist = distance_matrix[current][j]
            if nearest != -1:
                route.append(nearest)
                visited[nearest] = True
                current = nearest

        segments = []
        for i in range(len(route) - 1):
            spot_a = spots[route[i]]
            spot_b = spots[route[i + 1]]
            if real_roads:
                leg = await get_road_router().get_leg(spot_a, spot_b)
                distance_km = leg["distance_km"]
                duration_min = leg["duration_minutes"]
                source = leg["source"]
            else:
                distance_km = round(distance_matrix[route[i]][route[i + 1]], 2)
                duration_min = round(distance_km / FALLBACK_SPEED_KMH * 60 + 10, 1)
                source = "haversine"

            segments.append(
                {
                    "from": spot_a["id"],
                    "to": spot_b["id"],
                    "distance_km": round(distance_km, 2),
                    "estimated_time_min": int(round(duration_min)),
                    "duration_minutes": duration_min,
                    "source": source,
                }
            )

        total_distance = sum(segment["distance_km"] for segment in segments)
        total_time = sum(int(spot.get("duration", 120)) for spot in spots)
        travel_time = sum(segment["duration_minutes"] for segment in segments)

        return {
            "optimized_order": [spots[i]["id"] for i in route],
            "total_distance_km": round(total_distance, 2),
            "estimated_time_minutes": int(total_time + travel_time),
            "segments": segments,
        }

    def _haversine(self, lat1: float, lng1: float, lat2: float, lng2: float) -> float:
        """兼容旧接口：两点球面距离（km）"""
        return _haversine(lat1, lng1, lat2, lng2)


class RouteTool:
    """路线规划工具（LangChain 版本）"""

    name = "plan_route"
    description = """规划旅游路线，计算景点之间的最优顺序和交通方案。
    当用户需要了解景点之间的交通方式、预计时间时使用。
    输入：景点列表（通过工具调用获得）"""

    async def run(self, spots_json: str) -> str:
        """执行路线规划"""
        import json

        try:
            spots = json.loads(spots_json)
        except json.JSONDecodeError:
            return "景点数据格式错误，无法规划路线。"

        optimizer = RouteOptimizer()
        result = await optimizer.optimize(spots, real_roads=True)

        output = "**🗺️ 路线规划结果：**\n\n"
        output += f"📍 途经景点：{len(result['optimized_order'])} 个\n"
        output += f"📏 总距离：{result['total_distance_km']} km\n"
        output += f"⏱️ 预计时间：{result['estimated_time_minutes']} 分钟\n\n"

        for index, segment in enumerate(result.get("segments", []), 1):
            output += f"{index}. → {segment['to']}\n"
            output += (
                f"   📏 {segment['distance_km']} km | "
                f"⏱️ {segment['estimated_time_min']} 分钟\n\n"
            )

        return output
