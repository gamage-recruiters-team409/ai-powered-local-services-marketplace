# Messaging & Real-Time Delivery (`WP06`)

## WebSocket / STOMP Endpoint

- **Endpoint**: `/ws` (raw WebSocket STOMP only — SockJS is intentionally disabled so `SecurityConfig` continues to permit `GET /ws` exclusively and reject `POST /ws` and `/ws/**`).
- **Allowed Origins**: Configured via `app.websocket.allowed-origins` (env `WEBSOCKET_ALLOWED_ORIGIN`, default `http://localhost:5173`).

## Authentication & Authorization (`WebSocketAuthChannelInterceptor`)

- **`CONNECT` / `STOMP` frame**:
  - Must include header `Authorization: Bearer <accessToken>`.
  - Token is validated with `AuthService.validateAccessToken(token)` (verifies signature, expiry, `ACCESS` token type, active account status, DB role match, and `mustChangePassword == false`).
  - Sets `StompPrincipal(userId, role)` whose `Principal.getName()` equals `userId` so Spring's `/user/queue/...` routing binds strictly to the authenticated user's ID, and tracks the session token in `WebSocketSessionRegistry`.
  - Missing, malformed, invalid, or expired tokens are rejected.
- **Session Lifecycle Enforcement (`WebSocketSessionLifecycleService` & `WebSocketOutboundAuthChannelInterceptor`)**:
  - Established sessions are re-validated through WP01 `AuthService.validateAccessToken(token)` on `SUBSCRIBE`, heartbeats, pre-push delivery checks, and outbound STOMP `MESSAGE` frames.
  - If an access token expires or the user account becomes suspended, deactivated, role-changed, or `mustChangePassword`, outbound `MESSAGE` frames are dropped before leaving the broker and the WebSocket session is closed with `CloseStatus.POLICY_VIOLATION`.
- **`SUBSCRIBE` frame**:
  - Only `/user/queue/messages` and `/user/queue/notifications` are permitted.
  - Any subscription to another user's path (`/user/<other>/queue/...`), raw broker queues (`/queue/...`), topics (`/topic/...`), or `/app/...` is rejected.
- **`SEND` frame**:
  - Client `SEND` frames are rejected. Messages are always sent via the authenticated REST endpoint `POST /api/v1/bookings/{bookingId}/messages`.

## Server-Pushed Destinations & Payloads

- **`/user/queue/messages`** — pushed best-effort to the other booking participant after message persistence (and post-commit when transactional).
  - Payload (`RealTimeMessagePayload`):
    - `id` (string)
    - `conversationId` (string)
    - `bookingId` (string)
    - `senderId` (string)
    - `body` (string or `null`; contact details masked via `ContactMasker` before booking confirmation; `null` when `status == HIDDEN`)
    - `status` (`VISIBLE` | `HIDDEN`)
    - `createdAt` (ISO-8601 instant)
- **`/user/queue/notifications`** — pushed best-effort to the recipient after notification persistence in `NotificationServiceImpl.notify(...)` (post-commit) and `NotificationServiceImpl.deliverOnce(...)` (post-insert, skipped on `ALREADY_DELIVERED`, `RECIPIENT_INACTIVE`, `FAILED`).
  - Payload (`NotificationResponse`): `id`, `type`, `title`, `message`, `bookingId`, `data`, `createdAt`, `readAt`, `read`.

Push delivery checks `SimpUserRegistry` first and skips users without an active WebSocket session. Failures never fail message send or notification persistence, and message bodies are never logged.

## Transport Limits & Heartbeats (`application.properties`)

- `app.websocket.message-size-limit-bytes` (`WEBSOCKET_MESSAGE_SIZE_LIMIT_BYTES`, default `16384`)
- `app.websocket.send-buffer-size-limit-bytes` (`WEBSOCKET_SEND_BUFFER_SIZE_LIMIT_BYTES`, default `65536`)
- `app.websocket.send-time-limit-ms` (`WEBSOCKET_SEND_TIME_LIMIT_MS`, default `10000`)
- `app.websocket.heartbeat-server-ms` (`WEBSOCKET_HEARTBEAT_SERVER_MS`, default `10000`)
- `app.websocket.heartbeat-client-ms` (`WEBSOCKET_HEARTBEAT_CLIENT_MS`, default `10000`)

## Polling Fallback

Real-time WebSocket delivery is strictly additive; clients always fall back to cursor polling (`GET /api/v1/bookings/{bookingId}/messages?since=...&afterId=...`) and notification polling (`GET /api/v1/notifications?unread=true`) whenever the socket is disconnected and reconcile on reconnect.
