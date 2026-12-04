"""景点搜索工具"""

import logging
from typing import Any, Dict, List, Optional

from app.rag.chain import RAGChain

logger = logging.getLogger(__name__)

STYLE_KEYWORDS = {
    "relaxed": "休闲 放松 舒适",
    "adventurous": "刺激 冒险 挑战",
    "cultural": "历史 文化 博物馆",
    "family": "亲子 儿童 家庭",
    "romantic": "浪漫 情侣 约会",
    "foodie": "美食 餐厅 小吃",
    "photography": "风景 拍照 美景",
    "business": "商务 便捷 市中心",
}


class SpotSearchTool:
    """景点搜索工具"""

    def __init__(self):
        self.rag = RAGChain()

    async def search(
        self,
        query: str,
        city: Optional[str] = None,
        category: Optional[str] = None,
        top_k: int = 10,
    ) -> List[Dict[str, Any]]:
        """搜索景点"""
        search_query = f"{city} {query}" if city else query

        results = await self.rag.search_spots(
            query=search_query,
            top_k=top_k,
            filters={"city": city, "category": category}
            if city or category
            else None,
        )

        if results:
            return results

        # 向量库为空时，回退到景点库
        from app.services.spot_service import SpotService

        service = SpotService()
        return await service.search_spots(city=city, category=category, limit=top_k)

    async def get_spot_detail(self, spot_id: str) -> Optional[Dict[str, Any]]:
        """获取景点详情"""
        from app.services.spot_service import SpotService

        service = SpotService()
        return await service.get_spot_by_id(spot_id)

    async def get_recommendations(
        self, city: str, style: str = "relaxed", limit: int = 10
    ) -> List[Dict[str, Any]]:
        """获取景点推荐"""
        keywords = STYLE_KEYWORDS.get(style, "")
        query = f"{city} {keywords} 必去"
        return await self.search(query, city=city, top_k=limit)


class SpotTool:
    """景点工具（LangChain Tool 风格）"""

    name = "search_spots"
    description = """搜索热门景点信息。当用户询问某地的景点、必去的地方、推荐游览的地方时使用。
    输入：目的地城市和偏好（如：亲子、浪漫、美食等）"""

    async def run(self, city: str, preference: str = "") -> str:
        """执行景点搜索"""
        tool = SpotSearchTool()
        spots = await tool.get_recommendations(city=city, style=preference, limit=10)

        if not spots:
            return f"抱歉，没有找到 {city} 相关的景点信息。"

        result = f"**{city} 热门景点推荐：**\n\n"
        for index, spot in enumerate(spots, 1):
            result += f"{index}. **{spot['name']}**\n"
            result += f"   📍 {spot.get('address', '地址未知')}\n"
            result += f"   ⭐ 评分: {spot.get('rating', 'N/A')}\n"
            result += f"   ⏱️ 建议游览: {spot.get('recommend_duration', 120)} 分钟\n"
            ticket = spot.get("ticket_info") or {}
            price = ticket.get("price") if isinstance(ticket, dict) else None
            result += f"   💰 门票: {price if price not in (None, '', 0) else '免费'}\n\n"

        return result
