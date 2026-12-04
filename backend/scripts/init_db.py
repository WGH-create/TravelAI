"""初始化数据库"""

import asyncio
import sys
from pathlib import Path

# 允许直接执行：python scripts/init_db.py
sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from app.database import init_db  # noqa: E402
from app.models import Booking, ItineraryDay, ItinerarySpot, Spot, Trip, User  # noqa: F401,E402


async def main() -> None:
    await init_db()
    print("✅ 数据库表已创建")


if __name__ == "__main__":
    asyncio.run(main())
