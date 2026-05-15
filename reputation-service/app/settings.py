"""Configuration from environment variables only (Docker / orchestrator injects these)."""

from functools import lru_cache

from pydantic import Field
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(
        env_file_encoding="utf-8",
        extra="ignore",
    )

    service_host: str = Field(default="0.0.0.0", validation_alias="REPUTATION_SERVICE_HOST")
    service_port: int = Field(default=8000, validation_alias="REPUTATION_SERVICE_PORT")

    internal_api_key: str = Field(default="", validation_alias="REPUTATION_INTERNAL_API_KEY")
    redis_enabled: bool = Field(default=True, validation_alias="REPUTATION_REDIS_ENABLED")
    redis_host: str = Field(default="redis", validation_alias="REPUTATION_REDIS_HOST")
    redis_port: int = Field(default=6379, validation_alias="REPUTATION_REDIS_PORT")
    redis_db: int = Field(default=0, validation_alias="REPUTATION_REDIS_DB")
    ai_result_ttl_seconds: int = Field(default=600, validation_alias="REPUTATION_AI_RESULT_TTL_SECONDS")
    behavior_history_ttl_seconds: int = Field(
        default=86400, validation_alias="BEHAVIOR_HISTORY_TTL_SECONDS"
    )

    deepseek_enabled: bool = Field(default=False, validation_alias="DEEPSEEK_ENABLED")
    deepseek_api_key: str = Field(default="", validation_alias="DEEPSEEK_API_KEY")
    deepseek_model: str = Field(default="deepseek-chat", validation_alias="DEEPSEEK_MODEL")


@lru_cache
def get_settings() -> Settings:
    return Settings()
