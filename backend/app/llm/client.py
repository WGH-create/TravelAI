"""LLM 客户端"""

import asyncio
import json
import logging
import re
from dataclasses import dataclass
from typing import Any, AsyncIterator, Dict, List, Optional

from app.config import get_settings

logger = logging.getLogger(__name__)
settings = get_settings()


@dataclass
class Generation:
    """单条生成结果"""

    text: str


@dataclass
class LLMResult:
    """生成结果（兼容 LangChain LLMResult 的取值方式）"""

    generations: List[List[Generation]]


def _prompt_text(prompts: Any) -> str:
    """把 str / list / 消息列表统一成纯文本"""
    if isinstance(prompts, str):
        return prompts
    if isinstance(prompts, (list, tuple)):
        parts = []
        for item in prompts:
            if isinstance(item, str):
                parts.append(item)
            elif isinstance(item, dict):
                parts.append(str(item.get("content", "")))
            else:
                parts.append(str(item))
        return "\n".join(parts)
    return str(prompts)


class MockLLMClient:
    """
    演示模式 LLM。

    未配置任何 API Key 时启用，基于规则从提示词中抽取信息，
    输出结构化的需求 JSON 或可读的行程草稿，保证项目开箱可跑。
    """

    provider = "mock"

    CITY_ALIASES = {
        "日本东京": "东京",
        "东京": "东京",
        "tokyo": "东京",
        "京都": "京都",
        "大阪": "大阪",
        "三亚": "三亚",
        "丽江": "丽江",
        "大理": "大理",
        "曼谷": "曼谷",
        "泰国曼谷": "曼谷",
        "北京": "北京",
        "上海": "上海",
        "成都": "成都",
        "西安": "西安",
        "杭州": "杭州",
        "重庆": "重庆",
        "厦门": "厦门",
        "青岛": "青岛",
        "桂林": "桂林",
        "昆明": "昆明",
        "新加坡": "新加坡",
        "巴黎": "巴黎",
    }

    STYLE_KEYWORDS = {
        "亲子": "family",
        "家庭": "family",
        "蜜月": "romantic",
        "情侣": "romantic",
        "浪漫": "romantic",
        "商务": "business",
        "美食": "foodie",
        "摄影": "photography",
        "文化": "cultural",
        "历史": "cultural",
        "探险": "adventurous",
        "徒步": "adventurous",
        "休闲": "relaxed",
        "度假": "relaxed",
    }

    async def agenerate(self, prompts: Any) -> LLMResult:
        text = _prompt_text(prompts)

        if "分析用户的旅行需求" in text:
            payload = self._extract_requirements(text)
            return LLMResult([[Generation(json.dumps(payload, ensure_ascii=False))]])

        if "专业的旅行规划师" in text or "行程规划" in text:
            return LLMResult([[Generation(self._mock_itinerary(text))]])

        return LLMResult([[Generation("已收到你的需求，我会据此安排行程。")]])

    async def achat(self, messages: List[Dict[str, str]]) -> str:
        text = "\n".join(str(m.get("content", "")) for m in messages)
        result = await self.agenerate(text)
        return result.generations[0][0].text

    async def astream(self, prompts: Any) -> AsyncIterator[str]:
        """演示模式按行匀速输出，模拟真实的 token 流。"""
        text = (await self.agenerate(prompts)).generations[0][0].text
        for chunk in self._split_text(text):
            yield chunk
            await asyncio.sleep(0.018)

    @staticmethod
    def _split_text(text: str, max_chars: int = 72) -> List[str]:
        chunks: List[str] = []
        for line in (text or "").splitlines(keepends=True):
            while len(line) > max_chars:
                chunks.append(line[:max_chars])
                line = line[max_chars:]
            if line:
                chunks.append(line)
        return chunks or ([text] if text else [])

    # ------------------------------------------------------------------ #
    # 规则抽取
    # ------------------------------------------------------------------ #
    def _extract_requirements(self, prompt: str) -> Dict[str, Any]:
        message = prompt
        marker = "用户输入:"
        if marker in prompt:
            message = prompt.split(marker, 1)[1]

        destination = self._extract_city(message)
        days = self._extract_days(message)
        travelers = self._extract_travelers(message)
        budget = self._extract_budget(message)
        style = self._extract_style(message)

        date_range = self._extract_date_range(message)
        if date_range:
            start_date, end_date = date_range
            days = max(1, (end_date - start_date).days + 1)
        else:
            start_date = self._extract_start_date(message, days)
            end_date = None
            if start_date:
                from datetime import timedelta

                end_date = start_date + timedelta(days=days - 1)

        return {
            "destination": destination,
            "start_date": start_date.isoformat() if start_date else None,
            "end_date": end_date.isoformat() if end_date else None,
            "budget": budget,
            "travelers": travelers,
            "travel_style": style,
        }

    def _extract_city(self, message: str) -> Optional[str]:
        lowered = message.lower()
        for alias, city in self.CITY_ALIASES.items():
            if alias in message or alias in lowered:
                return city
        match = re.search(r"去([\u4e00-\u9fa5]{2,8})", message)
        if match:
            return match.group(1)
        return None

    def _extract_days(self, message: str) -> int:
        match = re.search(r"(\d+)\s*[天日]", message)
        if match:
            return max(1, min(int(match.group(1)), 20))
        match = re.search(r"([一二三四五六七八九十两]+)\s*[天日]", message)
        if match:
            return max(1, min(self._chinese_number(match.group(1)), 20))
        return 3

    @staticmethod
    def _chinese_number(text: str) -> int:
        """简单中文数字转换（支持一到十五）"""
        digits = {
            "一": 1,
            "二": 2,
            "两": 2,
            "三": 3,
            "四": 4,
            "五": 5,
            "六": 6,
            "七": 7,
            "八": 8,
            "九": 9,
        }
        if text == "十":
            return 10
        if "十" in text:
            left, _, right = text.partition("十")
            tens = digits.get(left, 1) if left else 1
            ones = digits.get(right, 0) if right else 0
            return tens * 10 + ones
        return digits.get(text, 3)

    def _extract_travelers(self, message: str) -> int:
        match = re.search(r"(\d+)\s*(?:个)?人", message)
        if match:
            return max(1, min(int(match.group(1)), 50))
        match = re.search(r"(两人|二人|三人|一家三?口|情侣)", message)
        if match:
            return 3 if "三" in match.group(1) else 2
        return 1

    def _extract_budget(self, message: str) -> Optional[int]:
        match = re.search(r"预算\s*(?:大约|大概)?\s*(\d+(?:\.\d+)?)\s*万", message)
        if match:
            return int(float(match.group(1)) * 10000)
        match = re.search(r"预算\s*(?:大约|大概)?\s*(\d+(?:\.\d+)?)\s*(?:元|块)", message)
        if match:
            return int(float(match.group(1)))
        match = re.search(r"预算\s*(\d+)", message)
        if match:
            return int(match.group(1))
        # “1人，两千”“就 2000 块”这种没写“预算”的口语表达
        match = re.search(r"([一二三四五六七八九十百千万两]{1,6})(?![人天日个岁月年])", message)
        if match:
            amount = self._chinese_amount(match.group(1))
            if 100 <= amount <= 1000000:
                return amount
        match = re.search(r"(?:^|[，,、；;\s])(\d{3,6})(?:\s*(?:元|块))?(?:$|[，,、；;\s])", message)
        if match:
            return int(match.group(1))
        return None

    @staticmethod
    def _chinese_amount(text: str) -> int:
        """把“两千”“一万五”“三千八”转成整数金额"""
        digits = {
            "一": 1, "二": 2, "两": 2, "三": 3, "四": 4,
            "五": 5, "六": 6, "七": 7, "八": 8, "九": 9,
        }
        units = {"十": 10, "百": 100, "千": 1000, "万": 10000}
        total = 0
        section = 0
        number = 0
        last_unit = 0
        for char in text:
            if char in digits:
                number = digits[char]
            elif char in units:
                unit = units[char]
                last_unit = unit
                if unit == 10000:
                    section = (section + number) * unit
                    total += section
                    section = 0
                else:
                    section += (number or 1) * unit
                number = 0
        if number > 0 and last_unit:
            value = number * (last_unit // 10)
            if last_unit == 10000:
                total += value
            else:
                section += value
        return total + section

    def _extract_style(self, message: str) -> str:
        for keyword, style in self.STYLE_KEYWORDS.items():
            if keyword in message:
                return style
        return "relaxed"

    def _extract_date_range(self, message: str):
        """解析「12月5号到9号」「2026-12-05 到 2026-12-09」这类日期区间"""
        from datetime import date

        iso_match = re.search(
            r"(20\d{2})-(\d{1,2})-(\d{1,2})\s*(?:到|至|~|—|-)\s*"
            r"(20\d{2})-(\d{1,2})-(\d{1,2})",
            message,
        )
        if iso_match:
            try:
                start = date(
                    int(iso_match.group(1)),
                    int(iso_match.group(2)),
                    int(iso_match.group(3)),
                )
                end = date(
                    int(iso_match.group(4)),
                    int(iso_match.group(5)),
                    int(iso_match.group(6)),
                )
            except ValueError:
                return None
            return (start, end) if end >= start else None

        match = re.search(
            r"(?:(\d{4})\s*年)?\s*(\d{1,2})\s*月\s*(\d{1,2})\s*[日号]?"
            r"\s*(?:到|至|~|—|-)\s*"
            r"(?:(\d{1,2})\s*月\s*)?(\d{1,2})\s*[日号]",
            message,
        )
        if not match:
            return None

        today = date.today()
        start_year = int(match.group(1)) if match.group(1) else today.year
        start_month = int(match.group(2))
        start_day = int(match.group(3))
        end_month = int(match.group(4)) if match.group(4) else start_month
        end_day = int(match.group(5))

        if not match.group(1) and start_month < today.month:
            start_year += 1

        try:
            start = date(start_year, start_month, start_day)
            end_year = start_year
            if end_month < start_month:
                end_year += 1
            end = date(end_year, end_month, end_day)
        except ValueError:
            return None

        if end < start:
            return None
        return start, end

    def _extract_start_date(self, message: str, days: int):
        from datetime import date, timedelta

        full_match = re.search(r"(20\d{2})[-/年](\d{1,2})[-/月](\d{1,2})", message)
        month_match = re.search(r"(\d{1,2})\s*月", message)

        if full_match:
            try:
                return date(
                    int(full_match.group(1)),
                    int(full_match.group(2)),
                    int(full_match.group(3)),
                )
            except ValueError:
                pass

        if month_match:
            month = int(month_match.group(1))
            if 1 <= month <= 12:
                today = date.today()
                year = today.year if month >= today.month else today.year + 1
                return date(year, month, 1)

        if "明天" in message:
            return date.today() + timedelta(days=1)
        if "下周" in message:
            return date.today() + timedelta(days=7)

        return date.today() + timedelta(days=7)

    def _mock_itinerary(self, prompt: str) -> str:
        destination = "目的地"
        for line in prompt.splitlines():
            if line.strip().startswith("目的地:"):
                destination = line.split(":", 1)[1].strip() or destination
                break

        days = 3
        match = re.search(r"出发日期: (\S+)\s*\n结束日期: (\S+)", prompt)
        if match:
            from app.utils.helpers import to_date

            start, end = to_date(match.group(1)), to_date(match.group(2))
            if start and end:
                days = max(1, (end - start).days + 1)

        names = re.findall(r'"name":\s*"([^"]+)"', prompt)
        unique_names = []
        for name in names:
            if name not in unique_names:
                unique_names.append(name)

        lines = [f"# {destination} {days} 日行程规划", ""]
        for index in range(days):
            lines.append(f"## Day {index + 1}")
            picks = unique_names[index * 3 : index * 3 + 3]
            if not picks:
                picks = ["城市漫步", "当地美食", "自由活动"]
            for spot in picks:
                lines.append(f"- 上午/下午游览 **{spot}**，建议预留 2 小时")
            lines.append("- 交通：同区域景点建议打车或地铁串联")
            lines.append("- 餐饮：优先选择当地特色餐馆，人均 80-150 元")
            lines.append("")

        lines.append("## 温馨提示")
        lines.append("- 出发前确认景点开放时间与是否需要预约")
        lines.append("- 根据天气准备雨具或防晒用品")
        return "\n".join(lines)


class OpenAICompatClient:
    """OpenAI 兼容客户端（OpenAI / DeepSeek / 通义千问）"""

    def __init__(self, provider: str, api_key: str, model: str, base_url: str):
        from openai import AsyncOpenAI

        self.provider = provider
        self.model = model
        self.client = AsyncOpenAI(api_key=api_key, base_url=base_url)

    async def agenerate(self, prompts: Any) -> LLMResult:
        text = _prompt_text(prompts)
        response = await self.client.chat.completions.create(
            model=self.model,
            messages=[{"role": "user", "content": text}],
            temperature=settings.OPENAI_TEMPERATURE,
            max_tokens=settings.OPENAI_MAX_TOKENS,
        )
        content = response.choices[0].message.content or ""
        return LLMResult([[Generation(content)]])

    async def achat(self, messages: List[Dict[str, str]]) -> str:
        response = await self.client.chat.completions.create(
            model=self.model,
            messages=messages,
            temperature=settings.OPENAI_TEMPERATURE,
            max_tokens=settings.OPENAI_MAX_TOKENS,
        )
        return response.choices[0].message.content or ""

    async def astream(self, prompts: Any) -> AsyncIterator[str]:
        text = _prompt_text(prompts)
        stream = await self.client.chat.completions.create(
            model=self.model,
            messages=[{"role": "user", "content": text}],
            temperature=settings.OPENAI_TEMPERATURE,
            max_tokens=settings.OPENAI_MAX_TOKENS,
            stream=True,
        )
        async for chunk in stream:
            if not getattr(chunk, "choices", None):
                continue
            delta = getattr(chunk.choices[0], "delta", None)
            content = getattr(delta, "content", None) if delta else None
            if content:
                yield content


class FallbackLLMClient:
    """真实模型调用失败时，自动降级到 Mock，避免整条链路不可用"""

    def __init__(self, primary: Any, fallback: MockLLMClient):
        self.primary = primary
        self.fallback = fallback
        self.provider = getattr(primary, "provider", "unknown")

    async def agenerate(self, prompts: Any) -> LLMResult:
        try:
            return await self.primary.agenerate(prompts)
        except Exception as exc:  # noqa: BLE001
            logger.warning(f"⚠️ LLM 调用失败，降级为演示模式: {exc}")
            return await self.fallback.agenerate(prompts)

    async def achat(self, messages: List[Dict[str, str]]) -> str:
        try:
            return await self.primary.achat(messages)
        except Exception as exc:  # noqa: BLE001
            logger.warning(f"⚠️ LLM 对话失败，降级为演示模式: {exc}")
            return await self.fallback.achat(messages)

    async def astream(self, prompts: Any) -> AsyncIterator[str]:
        emitted = False
        try:
            async for chunk in self.primary.astream(prompts):
                emitted = True
                yield chunk
            return
        except Exception as exc:  # noqa: BLE001
            if emitted:
                raise
            logger.warning(f"⚠️ LLM 流式调用失败，降级为演示模式: {exc}")
        async for chunk in self.fallback.astream(prompts):
            yield chunk


_llm_client: Optional[Any] = None


def _build_client() -> Any:
    mock = MockLLMClient()

    if settings.use_mock_llm:
        logger.info("🤖 LLM 运行在演示模式（未配置 API Key）")
        return mock

    provider = (settings.LLM_PROVIDER or "deepseek").lower()

    if provider == "openai" and settings.OPENAI_API_KEY:
        primary = OpenAICompatClient(
            "openai",
            settings.OPENAI_API_KEY,
            settings.OPENAI_MODEL,
            settings.OPENAI_BASE_URL,
        )
    elif provider == "qwen" and settings.QWEN_API_KEY:
        primary = OpenAICompatClient(
            "qwen",
            settings.QWEN_API_KEY,
            settings.QWEN_MODEL,
            settings.QWEN_BASE_URL,
        )
    elif provider == "deepseek" and settings.DEEPSEEK_API_KEY:
        primary = OpenAICompatClient(
            "deepseek",
            settings.DEEPSEEK_API_KEY,
            settings.DEEPSEEK_MODEL,
            settings.DEEPSEEK_BASE_URL,
        )
    else:
        logger.warning("⚠️ 未找到可用的 LLM 配置，使用演示模式")
        return mock

    return FallbackLLMClient(primary, mock)


def get_llm_client() -> Any:
    """获取 LLM 客户端（单例）"""
    global _llm_client
    if _llm_client is None:
        _llm_client = _build_client()
    return _llm_client
