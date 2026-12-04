"""天气查询工具

数据源优先级：
1. Open-Meteo（真实天气预报，全球覆盖，无需 API Key）
2. 内置模拟数据（网络异常 / 日期超出预报范围时兜底）

天气接口只返回未来 16 天内的预报；行程日期超出该范围时自动回落到模拟数据。
"""

import json
import logging
import random
import time
from datetime import date, timedelta
from pathlib import Path
from typing import Any, Dict, Optional, Tuple

import httpx

from app.config import get_settings

logger = logging.getLogger(__name__)
settings = get_settings()

WEEKDAYS = ["周一", "周二", "周三", "周四", "周五", "周六", "周日"]

OPEN_METEO_URL = "https://api.open-meteo.com/v1/forecast"

# WMO 天气代码 -> 中文描述 + 图标
WEATHER_CODES = {
    0: ("晴", "☀️"),
    1: ("大部晴朗", "🌤️"),
    2: ("多云", "⛅"),
    3: ("阴", "☁️"),
    45: ("雾", "🌫️"),
    48: ("雾凇", "🌫️"),
    51: ("毛毛雨", "🌦️"),
    53: ("毛毛雨", "🌦️"),
    55: ("毛毛雨", "🌦️"),
    56: ("冻雨", "🌧️"),
    57: ("冻雨", "🌧️"),
    61: ("小雨", "🌧️"),
    63: ("中雨", "🌧️"),
    65: ("大雨", "🌧️"),
    66: ("冻雨", "🌧️"),
    67: ("冻雨", "🌧️"),
    71: ("小雪", "🌨️"),
    73: ("中雪", "🌨️"),
    75: ("大雪", "🌨️"),
    77: ("雪粒", "🌨️"),
    80: ("阵雨", "🌦️"),
    81: ("阵雨", "🌦️"),
    82: ("强阵雨", "🌧️"),
    85: ("阵雪", "🌨️"),
    86: ("阵雪", "🌨️"),
    95: ("雷阵雨", "⛈️"),
    96: ("雷暴冰雹", "⛈️"),
    99: ("雷暴冰雹", "⛈️"),
}

# 城市中心坐标（种子数据缺失时兜底）
CITY_COORDS = {
    "东京": (35.6762, 139.6503),
    "京都": (35.0116, 135.7681),
    "大阪": (34.6937, 135.5023),
    "三亚": (18.2528, 109.5119),
    "丽江": (26.8721, 100.2299),
    "大理": (25.6065, 100.2676),
    "曼谷": (13.7563, 100.5018),
    "北京": (39.9042, 116.4074),
    "上海": (31.2304, 121.4737),
    "成都": (30.5728, 104.0668),
    "西安": (34.3416, 108.9398),
    "杭州": (30.2741, 120.1551),
    "厦门": (24.4798, 118.0894),
    "青岛": (36.0671, 120.3826),
    "桂林": (25.2736, 110.2900),
    "昆明": (25.0389, 102.7183),
}

# 简单内存缓存：避免同一行程里重复打网络
_WEATHER_CACHE: Dict[str, Tuple[float, Dict[str, Any]]] = {}
_CACHE_TTL_SECONDS = 30 * 60

_COORDS_CACHE: Optional[Dict[str, Tuple[float, float]]] = None


def _load_city_coords() -> Dict[str, Tuple[float, float]]:
    """从种子景点数据里按城市求平均坐标"""
    global _COORDS_CACHE
    if _COORDS_CACHE is not None:
        return _COORDS_CACHE

    coords: Dict[str, Tuple[float, float]] = dict(CITY_COORDS)
    try:
        seed_path = Path(__file__).resolve().parents[3] / "data" / "spots_seed.json"
        payload = json.loads(seed_path.read_text(encoding="utf-8"))
        spots = payload.get("spots", []) if isinstance(payload, dict) else payload
        grouped: Dict[str, list] = {}
        for spot in spots:
            city = spot.get("city")
            lat = spot.get("latitude")
            lng = spot.get("longitude")
            if city and lat is not None and lng is not None:
                grouped.setdefault(city, []).append((float(lat), float(lng)))
        for city, points in grouped.items():
            coords[city] = (
                sum(p[0] for p in points) / len(points),
                sum(p[1] for p in points) / len(points),
            )
    except Exception as exc:  # noqa: BLE001
        logger.warning(f"⚠️ 读取城市坐标失败，使用内置坐标: {exc}")

    _COORDS_CACHE = coords
    return coords


class WeatherTool:
    """天气查询工具（真实预报优先，模拟数据兜底）"""

    async def get_weather(
        self,
        city: str,
        start_date: Optional[date] = None,
        end_date: Optional[date] = None,
    ) -> Dict[str, Any]:
        """获取天气预报"""
        logger.info(f"🌤️ 查询 {city} 天气")

        provider = (getattr(settings, "WEATHER_PROVIDER", "open-meteo") or "").lower()
        if provider not in ("mock", "demo", ""):
            real = await self._fetch_open_meteo(city, start_date, end_date)
            if real:
                return real

        result = self._get_mock_weather(city, start_date, end_date)
        result["source"] = "mock"
        return result

    # ------------------------------------------------------------------ #
    # Open-Meteo
    # ------------------------------------------------------------------ #
    async def _fetch_open_meteo(
        self,
        city: str,
        start_date: Optional[date],
        end_date: Optional[date],
    ) -> Optional[Dict[str, Any]]:
        coords = _load_city_coords().get(city)
        if not coords:
            logger.info(f"ℹ️ 未找到 {city} 的坐标，天气使用模拟数据")
            return None

        base = start_date or date.today()
        end = end_date or (base + timedelta(days=6))

        # Open-Meteo 只提供未来 16 天预报，超出范围直接走兜底
        today = date.today()
        if (end - today).days > 16 or end < today:
            logger.info(f"ℹ️ {base} ~ {end} 超出天气预报范围，使用模拟数据")
            return None

        cache_key = f"{city}:{base.isoformat()}:{end.isoformat()}"
        cached = _WEATHER_CACHE.get(cache_key)
        if cached and time.time() - cached[0] < _CACHE_TTL_SECONDS:
            return cached[1]

        params = {
            "latitude": round(coords[0], 4),
            "longitude": round(coords[1], 4),
            "daily": "weather_code,temperature_2m_max,temperature_2m_min,"
            "precipitation_probability_max,wind_speed_10m_max",
            "timezone": "auto",
            "start_date": base.isoformat(),
            "end_date": end.isoformat(),
        }

        try:
            async with httpx.AsyncClient(timeout=15) as client:
                response = await client.get(OPEN_METEO_URL, params=params)
                response.raise_for_status()
                data = response.json()
        except Exception as exc:  # noqa: BLE001
            logger.warning(f"⚠️ Open-Meteo 调用失败: {exc}，使用模拟数据")
            return None

        daily = data.get("daily") or {}
        dates = daily.get("time") or []
        if not dates:
            logger.warning("⚠️ Open-Meteo 未返回预报，使用模拟数据")
            return None

        forecasts = []
        for index, day_text in enumerate(dates):
            day = date.fromisoformat(day_text)
            code = int(daily.get("weather_code", [0] * len(dates))[index] or 0)
            weather, icon = WEATHER_CODES.get(code, ("多云", "⛅"))
            high = daily.get("temperature_2m_max", [None] * len(dates))[index]
            low = daily.get("temperature_2m_min", [None] * len(dates))[index]
            rain_prob = daily.get("precipitation_probability_max", [None] * len(dates))[index]
            wind = daily.get("wind_speed_10m_max", [None] * len(dates))[index]

            forecasts.append(
                {
                    "date": day.isoformat(),
                    "weekday": WEEKDAYS[day.weekday()],
                    "weather": weather,
                    "icon": icon,
                    "temp_high": round(float(high), 1) if high is not None else None,
                    "temp_low": round(float(low), 1) if low is not None else None,
                    "rain_probability": rain_prob,
                    "wind": f"{round(float(wind))} km/h" if wind is not None else None,
                    "weather_code": code,
                }
            )

        result = {
            "city": city,
            "forecasts": forecasts,
            "tips": self._generate_weather_tips(forecasts),
            "source": "open-meteo",
            "provider": "Open-Meteo 真实预报",
        }
        _WEATHER_CACHE[cache_key] = (time.time(), result)
        logger.info(f"✅ Open-Meteo 返回 {city} {len(forecasts)} 天真实预报")
        return result

    # ------------------------------------------------------------------ #
    # 模拟数据兜底
    # ------------------------------------------------------------------ #
    def _get_mock_weather(
        self,
        city: str,
        start_date: Optional[date],
        end_date: Optional[date],
    ) -> Dict[str, Any]:
        """生成模拟天气数据（用于本地开发与演示）"""
        weather_types = [
            {"type": "晴", "icon": "☀️"},
            {"type": "多云", "icon": "⛅"},
            {"type": "阴", "icon": "☁️"},
            {"type": "小雨", "icon": "🌧️"},
        ]

        base_date = start_date or date.today()
        num_days = 7 if not end_date else (end_date - base_date).days + 1
        num_days = max(1, min(num_days, 14))

        coords = _load_city_coords().get(city)
        if coords:
            # 用纬度粗略估算当地气候，避免热带城市出现 20°C 的“冬天”
            base_high = 30 - abs(coords[0] - 25) * 0.45
            low_base = base_high - 7
            high_base = base_high
        else:
            low_base, high_base = 18, 29

        # 用城市 + 日期作为随机种子，保证同一天多次查询结果一致
        rng = random.Random(f"{city}-{base_date.isoformat()}")

        forecasts = []
        for offset in range(num_days):
            weather = rng.choice(weather_types)
            day = base_date + timedelta(days=offset)
            high = rng.randint(int(high_base) - 2, int(high_base) + 3)
            low = rng.randint(int(low_base) - 3, int(low_base) + 2)
            forecasts.append(
                {
                    "date": day.isoformat(),
                    "weekday": WEEKDAYS[day.weekday()],
                    "weather": weather["type"],
                    "icon": weather["icon"],
                    "temp_high": max(high, low + 3),
                    "temp_low": min(low, high - 3),
                    "wind": f"{rng.randint(1, 3)}级",
                    "pm25": rng.randint(20, 80),
                }
            )

        return {
            "city": city,
            "forecasts": forecasts,
            "tips": self._generate_weather_tips(forecasts),
            "source": "mock",
            "provider": "演示数据",
        }

    def _generate_weather_tips(self, forecasts: list) -> str:
        """根据天气预报生成出行建议"""
        tips = []

        rainy_days = [item for item in forecasts if "雨" in item.get("weather", "")]
        if rainy_days:
            tips.append(f"行程中有 {len(rainy_days)} 天可能有雨，建议携带雨具。")

        highs = [item["temp_high"] for item in forecasts if item.get("temp_high") is not None]
        avg_high = sum(highs) / max(len(highs), 1)
        if avg_high > 30:
            tips.append("气温较高，注意防暑防晒，多补充水分。")
        elif avg_high < 15:
            tips.append("气温较低，建议携带外套和保暖衣物。")

        return " ".join(tips) if tips else "天气总体良好，适合出行。"


class WeatherToolLangChain:
    """天气查询工具（LangChain 版本）"""

    name = "get_weather"
    description = """查询天气预报。当用户询问某地某时间的天气情况，或者需要根据天气安排行程时使用。
    输入：城市名称和日期范围"""

    async def run(self, city: str, start_date: str = "", end_date: str = "") -> str:
        """执行天气查询"""
        start = date.fromisoformat(start_date) if start_date else None
        end = date.fromisoformat(end_date) if end_date else None

        tool = WeatherTool()
        weather = await tool.get_weather(city, start, end)

        result = f"**{city} 天气预报（{weather.get('provider', '未知数据源')}）：**\n\n"
        for day in weather.get("forecasts", []):
            result += f"📅 {day['date']} ({day['weekday']})\n"
            result += f"   {day['icon']} {day['weather']} "
            result += (
                f"🌡️ {day.get('temp_low')}°C ~ {day.get('temp_high')}°C\n\n"
            )

        if weather.get("tips"):
            result += f"\n💡 **出行建议：** {weather['tips']}"

        return result
