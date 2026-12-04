"""预订查询工具（演示数据，生产环境接入真实供应商 API）"""

import hashlib
import logging
from datetime import date, timedelta
from typing import Any, Dict, List, Optional

from app.config import get_settings

logger = logging.getLogger(__name__)
settings = get_settings()


def _seed(*parts: Any) -> int:
    digest = hashlib.md5("|".join(str(part) for part in parts).encode()).hexdigest()
    return int(digest[:8], 16)


class FlightSearchTool:
    """机票查询工具"""

    async def search(
        self,
        from_city: str,
        to_city: str,
        depart_date: Optional[date] = None,
        travelers: int = 1,
    ) -> List[Dict[str, Any]]:
        """返回模拟航班列表"""
        logger.info(f"✈️ 查询 {from_city} → {to_city} 航班")

        rng = _seed(from_city, to_city, depart_date)
        airlines = [
            ("中国国航", "CA"),
            ("东方航空", "MU"),
            ("南方航空", "CZ"),
            ("春秋航空", "9C"),
            ("日本航空", "JL"),
        ]
        base_price = 1200 + (rng % 1800)

        options = []
        for index in range(4):
            airline, code = airlines[(rng + index) % len(airlines)]
            depart_hour = 7 + index * 4
            duration = 2 + (index % 3)
            options.append(
                {
                    "airline": airline,
                    "flight_no": f"{code}{100 + (rng + index) % 800}",
                    "from_city": from_city,
                    "to_city": to_city,
                    "depart_date": (depart_date or date.today()).isoformat(),
                    "departure_time": f"{depart_hour:02d}:{(rng + index * 7) % 60:02d}",
                    "arrival_time": f"{(depart_hour + duration) % 24:02d}:{(rng + index * 11) % 60:02d}",
                    "duration_hours": duration,
                    "price": int((base_price + index * 260) / max(travelers, 1)),
                    "cabin": "经济舱",
                    "seats_left": 3 + (rng + index) % 8,
                }
            )

        return options


class HotelSearchTool:
    """酒店查询工具"""

    async def search(
        self,
        city: str,
        check_in: Optional[date] = None,
        check_out: Optional[date] = None,
        travelers: int = 1,
        budget_per_night: Optional[int] = None,
    ) -> List[Dict[str, Any]]:
        """返回模拟酒店列表"""
        logger.info(f"🏨 查询 {city} 酒店")

        rng = _seed(city, check_in)
        names = [
            f"{city}中心花园酒店",
            f"{city}湾景国际饭店",
            f"{city}老街精品民宿",
            f"{city}站前商务酒店",
        ]
        areas = ["市中心", "滨海区", "老城区", "交通枢纽"]
        base = budget_per_night or (400 + rng % 600)

        options = []
        for index, name in enumerate(names):
            options.append(
                {
                    "name": name,
                    "city": city,
                    "location": areas[index % len(areas)],
                    "rating": round(4.0 + ((rng + index) % 9) / 10, 1),
                    "review_count": 300 + (rng + index * 37) % 4000,
                    "price": base + index * 120,
                    "check_in": (check_in or date.today()).isoformat(),
                    "check_out": (
                        check_out or (check_in or date.today()) + timedelta(days=1)
                    ).isoformat(),
                    "room_type": "双床房" if travelers > 1 else "大床房",
                    "breakfast": index % 2 == 0,
                }
            )

        return options


class BookingTool:
    """预订工具（LangChain 风格）"""

    name = "search_booking"
    description = """查询机票与酒店预订信息。
    当用户询问航班、酒店、价格，或需要为行程安排交通住宿时使用。"""

    async def run(
        self,
        city: str,
        from_city: str = "",
        travelers: int = 1,
        budget: Optional[int] = None,
    ) -> str:
        flights = await FlightSearchTool().search(from_city or "出发地", city, travelers=travelers)
        hotels = await HotelSearchTool().search(
            city, travelers=travelers, budget_per_night=budget
        )

        output = f"**✈️ 前往 {city} 的航班：**\n\n"
        for flight in flights[:3]:
            output += (
                f"- {flight['airline']} {flight['flight_no']} "
                f"{flight['departure_time']}-{flight['arrival_time']} "
                f"¥{flight['price']}\n"
            )

        output += f"\n**🏨 {city} 酒店推荐：**\n\n"
        for hotel in hotels[:3]:
            output += (
                f"- {hotel['name']}（{hotel['location']}）"
                f"⭐{hotel['rating']} ¥{hotel['price']}/晚\n"
            )

        return output
