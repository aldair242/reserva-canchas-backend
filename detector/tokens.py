import time
import secrets
import threading
from typing import Dict, Optional
from config import config

class TicketData:
    def __init__(self, purpose: str, expires_at: float):
        self.purpose = purpose
        self.expires_at = expires_at

class TokenManager:
    """
    Gestor de tickets efímeros de corta duración y único propósito.
    Evita exponer JWT en URLs y nunca registra tokens completos en logs.
    """
    def __init__(self):
        self._tickets: Dict[str, TicketData] = {}
        self._lock = threading.Lock()

    def create_ticket(self, purpose: str, ttl_seconds: Optional[int] = None) -> str:
        ttl = ttl_seconds or config.ticket_ttl_sec
        ticket = secrets.token_urlsafe(32)
        expires_at = time.time() + ttl
        with self._lock:
            self._cleanup_expired()
            self._tickets[ticket] = TicketData(purpose=purpose, expires_at=expires_at)
        return ticket

    def validate_and_consume(self, ticket: str, expected_purpose: str) -> bool:
        if not ticket:
            return False
        with self._lock:
            self._cleanup_expired()
            data = self._tickets.get(ticket)
            if not data:
                return False
            if time.time() > data.expires_at:
                self._tickets.pop(ticket, None)
                return False
            if data.purpose != expected_purpose:
                return False
            self._tickets.pop(ticket, None)
            return True

    def _cleanup_expired(self):
        now = time.time()
        expired_keys = [k for k, v in self._tickets.items() if now > v.expires_at]
        for k in expired_keys:
            self._tickets.pop(k, None)

token_manager = TokenManager()
