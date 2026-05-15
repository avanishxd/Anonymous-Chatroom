"""Stub heavy ML deps so unit tests run without torch/transformers installed locally."""

from __future__ import annotations

import sys
from unittest.mock import MagicMock

if "torch" not in sys.modules:
    torch_mock = MagicMock()

    @staticmethod
    def _no_grad():
        return MagicMock(__enter__=MagicMock(return_value=None), __exit__=MagicMock(return_value=False))

    torch_mock.no_grad = _no_grad
    sys.modules["torch"] = torch_mock

if "transformers" not in sys.modules:
    transformers = MagicMock()
    transformers.pipeline = MagicMock(return_value=MagicMock())
    sys.modules["transformers"] = transformers

if "redis" not in sys.modules:
    redis_mock = MagicMock()
    redis_mock.Redis = MagicMock()
    redis_mock.RedisError = Exception
    sys.modules["redis"] = redis_mock
