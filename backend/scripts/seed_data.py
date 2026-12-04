"""导入景点种子数据（数据库 + 向量库）"""

import asyncio
import json
import sys
from pathlib import Path

from sqlalchemy import select

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from app.database import AsyncSessionLocal, init_db  # noqa: E402
from app.models.user import User  # noqa: E402
from app.rag.chain import RAGChain  # noqa: E402
from app.services.spot_service import SpotService  # noqa: E402
from app.utils.auth import hash_password  # noqa: E402

SEED_FILE = Path(__file__).resolve().parent.parent / "data" / "spots_seed.json"
GUIDE_SEED_FILE = Path(__file__).resolve().parent.parent / "data" / "guides_seed.json"


async def ensure_demo_user() -> None:
    """创建演示账号 demo / demo123"""
    async with AsyncSessionLocal() as db:
        result = await db.execute(select(User).where(User.username == "demo"))
        if result.scalar_one_or_none():
            print("ℹ️ 演示账号已存在：demo / demo123")
            return

        db.add(
            User(
                username="demo",
                email="demo@example.com",
                password_hash=hash_password("demo123"),
                preferences={
                    "travel_style": "relaxed",
                    "budget_level": "comfort",
                    "pace": 3,
                    "notes": "喜欢历史建筑与当地美食",
                },
                risk_level="moderate",
            )
        )
        await db.commit()
        print("✅ 已创建演示账号：demo / demo123")


async def main() -> None:
    await init_db()

    service = SpotService()
    inserted = await service.seed_from_file(str(SEED_FILE))
    print(f"✅ 新增景点 {inserted} 条")

    spots = await service.search_spots(limit=500)
    rag = RAGChain()
    await rag.add_spots(spots)
    print(f"✅ 向量库已写入 {len(spots)} 个景点")

    if GUIDE_SEED_FILE.exists():
        guides = json.loads(GUIDE_SEED_FILE.read_text(encoding="utf-8"))
        await rag.add_guides(guides)
        print(f"✅ 向量库已写入 {len(guides)} 条攻略")

    await ensure_demo_user()


if __name__ == "__main__":
    asyncio.run(main())
