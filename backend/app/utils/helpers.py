"""工具函数"""

import json
import re
from datetime import date, datetime
from typing import Any, Optional


def parse_json_response(text: str) -> Any:
    """
    从 LLM 返回文本中提取 JSON。

    兼容 ```json 代码块、前后解释性文字、单引号 JSON 等常见情况。
    """
    if not text:
        raise ValueError("空响应，无法解析 JSON")

    cleaned = text.strip()

    # 去掉 markdown 代码块包裹
    fence = re.search(r"```(?:json)?\s*(.*?)\s*```", cleaned, re.DOTALL)
    if fence:
        cleaned = fence.group(1).strip()

    # 截取最外层 JSON 对象 / 数组
    first_obj = cleaned.find("{")
    first_arr = cleaned.find("[")
    candidates = [i for i in (first_obj, first_arr) if i != -1]
    if candidates:
        start = min(candidates)
        end_char = "}" if cleaned[start] == "{" else "]"
        end = cleaned.rfind(end_char)
        if end > start:
            cleaned = cleaned[start : end + 1]

    try:
        return json.loads(cleaned)
    except json.JSONDecodeError:
        # 尝试单引号 JSON
        try:
            return json.loads(cleaned.replace("'", '"'))
        except json.JSONDecodeError as exc:
            raise ValueError(f"JSON 解析失败: {exc}") from exc


def to_date(value: Any) -> Optional[date]:
    """将字符串 / 日期转换为 date 对象"""
    if value is None or value == "":
        return None
    if isinstance(value, date) and not isinstance(value, datetime):
        return value
    if isinstance(value, datetime):
        return value.date()
    if isinstance(value, str):
        for fmt in ("%Y-%m-%d", "%Y/%m/%d", "%Y.%m.%d"):
            try:
                return datetime.strptime(value.strip()[:10], fmt).date()
            except ValueError:
                continue
    return None


def to_int(value: Any, default: Optional[int] = None) -> Optional[int]:
    """安全转整数"""
    if value is None or value == "":
        return default
    try:
        return int(float(str(value).replace(",", "").replace("元", "").strip()))
    except (ValueError, TypeError):
        return default


def minutes_to_hhmm(minutes: int) -> str:
    """分钟数转 HH:MM"""
    minutes = max(0, int(minutes))
    return f"{minutes // 60:02d}:{minutes % 60:02d}"


def hhmm_to_minutes(value: str) -> int:
    """HH:MM 转分钟数"""
    try:
        hour, minute = value.split(":")
        return int(hour) * 60 + int(minute)
    except (ValueError, AttributeError):
        return 0


def safe_filename(name: str) -> str:
    """生成安全的文件名"""
    return re.sub(r"[^\w\u4e00-\u9fa5.-]+", "_", name).strip("_")
