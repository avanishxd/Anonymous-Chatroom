from __future__ import annotations

from collections import defaultdict, deque


class ContextService:
    def __init__(self, max_messages: int = 3) -> None:
        self.max_messages = max_messages
        self._session_context: dict[str, deque[str]] = defaultdict(lambda: deque(maxlen=max_messages))

    def recent(self, session_id: str, limit: int = 3) -> list[str]:
        if session_id not in self._session_context:
            return []
        data = list(self._session_context[session_id])
        return data[-limit:]

    def append(self, session_id: str, message: str) -> None:
        if not message.strip():
            return
        self._session_context[session_id].append(message.strip())
