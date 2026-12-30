"""Optional: turn the app's rule-based tutor report into a short written review.

The rules in core/ (Tutor.kt) find the problems and pick the next step, and
work without this. Claude only words them, see docs/adr/0007-tutor-and-grading.md.

Setup on the server: `pip install -r requirements-ai.txt` and credentials in
the environment (ANTHROPIC_API_KEY, or an `ant auth login` profile). Never put
a key in the repo or the app.

  DRUM_AI_MODEL        model to use (default claude-opus-5-6)
  DRUM_AI_DAILY_LIMIT  requests per day, 0 turns the feature off (default 50)
"""
from __future__ import annotations

import datetime
import os
import threading
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field

DEFAULT_MODEL = "claude-opus-5-6"
FALLBACK_BETA = "server-side-fallback-2026-07-01"

Instrument = Literal["KD", "SD", "HH", "TT", "CY", "OT"]


class Bars(BaseModel):
    first: int = Field(ge=1)
    last: int = Field(ge=1)


class Finding(BaseModel):
    kind: Literal["ALL_EARLY", "ALL_LATE", "DRUM_EARLY", "DRUM_LATE", "DRUM_MISSED",
                  "BARS_MISSED", "BARS_UNSTEADY", "UNSTEADY", "EXTRA_HITS"]
    value: float
    samples: int = Field(ge=0)
    instrument: Instrument | None = None
    bars: Bars | None = None


class NextStep(BaseModel):
    kind: Literal["START", "SLOW_DOWN", "LOOP_BARS", "REPEAT", "SPEED_UP", "WHOLE_SONG", "DONE"]
    speed: float = Field(gt=0, le=2)
    bars: Bars | None = None
    focus: Instrument | None = None


class TutorReport(BaseModel):
    """Same shape as TutorReport in core/. Has no song title and no free text."""
    model_config = ConfigDict(extra="ignore")

    version: Literal[1]
    level: int | None = Field(default=None, ge=1, le=5)
    levelAtSpeed: int | None = Field(default=None, ge=1, le=5)
    source: Literal["MIDI", "MIC"]
    passes: int = Field(ge=1)
    notes: int = Field(ge=1)
    accuracy: float = Field(ge=0, le=1)
    meanOffsetMs: float
    offsetStdMs: float
    speed: float = Field(gt=0, le=2)
    latencyMs: float = 0.0
    findings: list[Finding] = Field(max_length=20)
    next: NextStep


class Feedback(BaseModel):
    summary: str = Field(description="一到兩句，說這次練得如何")
    tips: list[str] = Field(description="一到三個具體練法，每個一到兩句")
    encouragement: str = Field(description="一句話，根據數據中做得好的地方")


SYSTEM = """\
你是打鼓老師，用台灣的繁體中文，語氣直接親切。你會收到 App 分析一位學生最近幾遍練習後的 JSON，請寫成簡短的回饋。

欄位說明：
- accuracy 是命中比例。meanOffsetMs 正值是偏慢、負值是偏快。offsetStdMs 是時間點的散布，越小越穩。speed 是播放速度，1.0 是原速。
- level 是原速的難度（1 最簡單，5 最難），levelAtSpeed 是目前速度的難度。
- findings 是找到的問題，重要的在前。value 的意義：ALL_*、DRUM_EARLY、DRUM_LATE、*UNSTEADY 是毫秒；*_MISSED 是漏打比例；EXTRA_HITS 是多打的音佔譜上音符的比例。DRUM_EARLY、DRUM_LATE 是和其他鼓件相比。samples 是根據幾個音。
- KD 大鼓、SD 小鼓、HH Hi-hat、TT Tom、CY 銅鈸、OT 其他。
- next 是 App 已經決定的下一步，畫面上會另外顯示。

規則：
- 只根據收到的數字。沒有列在 findings 的問題不要說，也不要猜測姿勢、器材或曲風。
- 練法要配合 next，不要建議不同的速度或小節。
- source 是 MIC 時，麥克風分不出鼓件，談到個別鼓件時語氣要保留。
- latencyMs 是 0 而且有 ALL_LATE 時，提醒可能是還沒設定輸入延遲。
- 小節編號照抄。不要用 Markdown。"""


class FeedbackUnavailable(Exception):
    """AI feedback isn't set up or is switched off here. The app keeps its rule-based text."""


class FeedbackFailed(Exception):
    """Claude was asked but gave no usable answer."""


class LimitReached(Exception):
    pass


_lock = threading.Lock()
_used: tuple[datetime.date, int] = (datetime.date.min, 0)


def _take_slot() -> None:
    """Counts requests per day, so a bug or a stranger on the LAN can't run up a bill."""
    global _used
    limit = int(os.environ.get("DRUM_AI_DAILY_LIMIT", "50"))
    if limit <= 0:
        raise FeedbackUnavailable("AI feedback is switched off")
    today = datetime.date.today()
    with _lock:
        n = _used[1] if _used[0] == today else 0
        if n >= limit:
            raise LimitReached(f"daily limit of {limit} reached")
        _used = (today, n + 1)


def write_feedback(report: TutorReport) -> Feedback:
    try:
        import anthropic
    except ImportError as e:
        raise FeedbackUnavailable("pip install -r requirements-ai.txt") from e

    _take_slot()
    try:
        client = anthropic.Anthropic(timeout=60.0, max_retries=1)
        response = client.beta.messages.parse(
            model=os.environ.get("DRUM_AI_MODEL", DEFAULT_MODEL),
            max_tokens=16000,
            system=SYSTEM,
            messages=[{"role": "user", "content": report.model_dump_json(exclude_none=True)}],
            output_format=Feedback,
            output_config={"effort": "low"},  # rewording a few numbers, not a hard problem
            betas=[FALLBACK_BETA],
            fallbacks="default",
        )
    except anthropic.AuthenticationError as e:
        raise FeedbackUnavailable("the Claude API rejected the credentials") from e
    except anthropic.RateLimitError as e:
        raise FeedbackFailed("Claude API rate limit, try again later") from e
    except anthropic.APIStatusError as e:
        raise FeedbackFailed(f"Claude API error {e.status_code}") from e
    except anthropic.APIConnectionError as e:
        raise FeedbackFailed("can't reach the Claude API") from e
    except ValueError as e:  # cut-off or invalid JSON (pydantic.ValidationError)
        raise FeedbackFailed("Claude's answer had the wrong format") from e
    except (TypeError, anthropic.AnthropicError) as e:  # the SDK found no credentials
        raise FeedbackUnavailable("no Claude API credentials on the server") from e
    if response.stop_reason != "end_turn" or response.parsed_output is None:
        raise FeedbackFailed(f"no usable answer ({response.stop_reason})")
    return response.parsed_output
