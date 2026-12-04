"""高德 POI 补足工具

只在本地景点知识库检索为空时调用，把结果标准化成 TravelAI 的景点结构，
再写回 SQLite 景点库和向量知识库，避免同一城市反复请求高德。
"""

import logging
import re
from typing import Any, Dict, List, Optional

import httpx

from app.config import get_settings
from app.rag.chain import normalize_city

logger = logging.getLogger(__name__)

AMAP_TEXT_SEARCH_URL = "https://restapi.amap.com/v3/place/text"

# 明确不属于“景点”的 POI 类型，直接丢弃
_EXCLUDED_TYPE_KEYWORDS = (
    "餐饮服务",
    "购物服务",
    "住宿服务",
    "公司企业",
    "生活服务",
    "医疗保健",
    "政府机构",
    "汽车服务",
    "金融保险",
    "教育培训",
    "商务住宅",
    "道路附属",
)

_SIGHT_TYPE_KEYWORDS = (
    "风景名胜",
    "公园",
    "博物馆",
    "寺庙",
    "道观",
    "教堂",
    "游乐",
    "景点",
    "观景",
    "古镇",
    "温泉",
    "动物园",
    "水族馆",
)

# 高德会把社区公园、市民广场等归到“公园”，但对旅行者价值很低
_EXCLUDED_NAME_KEYWORDS = (
    "市民公园",
    "市民广场",
    "社区公园",
    "小区",
    "停车场",
    "游客中心",
    "游客服务中心",
    "售票处",
)

_CITY_SUFFIXES = ("特别行政区", "自治州", "自治区", "地区", "城市", "市", "盟", "县", "区")


def _clean_city_name(name: Optional[str]) -> str:
    text = re.sub(r"\s+", "", str(name or ""))
    for suffix in _CITY_SUFFIXES:
        if text.endswith(suffix):
            text = text[: -len(suffix)]
    return text


class AmapPOITool:
    """高德 Web 服务 POI 检索（非 JS API）"""

    name = "amap_poi_search"

    def __init__(self, api_key: Optional[str] = None, limit: Optional[int] = None):
        settings = get_settings()
        self.api_key = api_key or settings.AMAP_API_KEY
        self.enabled = bool(settings.AMAP_POI_ENABLED and self.api_key)
        self.limit = limit or settings.AMAP_POI_LIMIT

    async def search(
        self,
        city: str,
        limit: Optional[int] = None,
        keywords: str = "景点",
    ) -> List[Dict[str, Any]]:
        """按城市检索景点，返回已标准化、可直接入库的景点列表"""
        if not self.enabled:
            logger.info("ℹ️ 未配置高德 Key 或已关闭 POI 补足，跳过外部检索")
            return []

        target_city = normalize_city(city) or city
        page_size = min(max(int(limit or self.limit), 1), 25)

        try:
            async with httpx.AsyncClient(timeout=20.0) as client:
                response = await client.get(
                    AMAP_TEXT_SEARCH_URL,
                    params={
                        "key": self.api_key,
                        "keywords": keywords,
                        "city": target_city,
                        "citylimit": "true",
                        "offset": page_size,
                        "page": 1,
                        "extensions": "all",
                    },
                )
                response.raise_for_status()
                payload = response.json()
        except Exception as exc:  # noqa: BLE001
            # 不打印异常详情，避免请求 URL 中的 Key 进入日志
            logger.warning("⚠️ 高德 POI 请求失败: %s", type(exc).__name__)
            return []

        if str(payload.get("status")) != "1":
            logger.warning(
                "⚠️ 高德 POI 返回异常: %s / %s",
                payload.get("info"),
                payload.get("infocode"),
            )
            return []

        spots: List[Dict[str, Any]] = []
        seen_names: set[str] = set()
        for poi in payload.get("pois") or []:
            if not self._belongs_to_city(poi, target_city):
                continue
            if not self._is_attraction(poi):
                continue
            normalized = self._normalize(poi, target_city)
            if not normalized:
                continue
            key = re.sub(r"\s+", "", normalized["name"])[:40]
            if key in seen_names:
                continue
            seen_names.add(key)
            spots.append(normalized)

        # 高德不返回点评量，只能按评分排序；评分相同保留高德原始顺序
        spots.sort(key=lambda item: float(item.get("rating") or 0), reverse=True)
        result = spots[:page_size]
        logger.info("✅ 高德 POI 命中 %s 个可用景点（城市=%s）", len(result), target_city)
        return result

    @staticmethod
    def _belongs_to_city(poi: Dict[str, Any], city: str) -> bool:
        """高德对境外城市会忽略 city 参数，必须用返回的 cityname 再校验"""
        cityname = poi.get("cityname") or ""
        if not cityname:
            return False
        target = _clean_city_name(city)
        actual = _clean_city_name(cityname)
        if not target or not actual:
            return False
        return target in actual or actual in target

    @staticmethod
    def _is_attraction(poi: Dict[str, Any]) -> bool:
        poi_type = str(poi.get("type") or "")
        name = str(poi.get("name") or "")
        if any(keyword in name for keyword in _EXCLUDED_NAME_KEYWORDS):
            return False
        if any(keyword in poi_type for keyword in _EXCLUDED_TYPE_KEYWORDS):
            return False
        return any(keyword in poi_type or keyword in name for keyword in _SIGHT_TYPE_KEYWORDS)

    def _normalize(self, poi: Dict[str, Any], city: str) -> Optional[Dict[str, Any]]:
        raw_name = re.sub(r"<[^>]+>", "", str(poi.get("name") or "")).strip()
        if not raw_name:
            return None

        location = str(poi.get("location") or "")
        parts = location.split(",")
        if len(parts) != 2:
            return None
        try:
            longitude = float(parts[0])
            latitude = float(parts[1])
        except (TypeError, ValueError):
            return None

        poi_type = str(poi.get("type") or "")
        biz_ext = poi.get("biz_ext") or {}
        rating = self._to_float(biz_ext.get("rating"))
        price = self._to_float(biz_ext.get("cost"))
        open_time = biz_ext.get("open_time") or biz_ext.get("opentime2") or ""
        if isinstance(open_time, list):
            open_time = ""
        open_time = str(open_time).strip()

        category = self._guess_category(poi_type, raw_name)
        address = str(poi.get("address") or "").strip()
        if isinstance(poi.get("address"), list):
            address = ""

        photos = [
            str(photo.get("url"))
            for photo in (poi.get("photos") or [])
            if isinstance(photo, dict) and photo.get("url")
        ][:3]

        type_parts = [part.strip() for part in poi_type.split(";") if part.strip()]
        tags = [category, "高德POI"] + type_parts[:4]

        description = (
            f"{raw_name}是{city}的{category}，高德分类为“{poi_type or '景点'}”，"
            f"地址位于{address or city}。"
            f"{f'高德评分 {rating}。' if rating else ''}"
            f"{f'开放时间：{open_time}。' if open_time else ''}"
            "该条目由高德 POI 检索补入本地知识库，具体开放信息与门票以景区现场公告为准。"
        )

        return {
            "name": raw_name,
            "name_en": "",
            "city": city,
            "country": "中国",
            "category": category,
            "latitude": latitude,
            "longitude": longitude,
            "address": address,
            "description": description,
            "ticket_info": {
                "price": price if price is not None else 0,
                "currency": "CNY",
                "note": "高德 POI 未提供完整票价，以景区现场为准",
            },
            "rating": rating or 0,
            "review_count": 0,
            "recommend_duration": self._recommend_duration(category, poi_type),
            "tags": tags,
            "images": photos,
            "opening_hours": {"open": open_time, "close": ""} if open_time else {},
            "best_season": [],
        }

    @staticmethod
    def _guess_category(poi_type: str, name: str) -> str:
        text = f"{poi_type} {name}"
        if "博物馆" in text:
            return "博物馆"
        if "寺庙" in text or "道观" in text or "教堂" in text:
            return "寺庙"
        if "温泉" in text:
            return "温泉"
        if "古镇" in text:
            return "古镇"
        if "游乐" in text or "主题乐园" in text:
            return "主题乐园"
        if "观景" in text:
            return "观景台"
        if "公园" in text:
            return "公园"
        if "国家级景点" in text or "风景名胜" in text:
            return "自然风光"
        if "旅游景点" in text or "景点" in text:
            return "地标"
        return "地标"

    @staticmethod
    def _recommend_duration(category: str, poi_type: str) -> int:
        if category == "博物馆":
            return 180
        if category == "主题乐园":
            return 240
        if category == "寺庙":
            return 90
        if category in {"自然风光", "公园", "古镇", "温泉"}:
            return 150
        if "国家级景点" in poi_type:
            return 180
        return 120

    @staticmethod
    def _to_float(value: Any) -> Optional[float]:
        if value is None or isinstance(value, (list, dict)):
            return None
        try:
            return float(str(value).strip())
        except (TypeError, ValueError):
            return None
