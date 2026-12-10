# Архитектура

```
Child DPC ──WSS /ws/child──┐
                          ├─> API (Fastify, TS) ──> Postgres 16 + PostGIS (состояние, история)
Parent app ──WSS /ws/parent┘         │
                                     └─> Redis: Streams pc:events (брокер) + коды пар

Parent app ──REST /api/**──> API
```

## Почему так

| Решение | Причина |
|---|---|
| WebSocket вместо FCM | FCM (`mtalk.google.com:5228`) в РФ ненадёжен; свой канал не зависит от Google |
| Redis Streams, не RabbitMQ | одна инфра-зависимость; `XADD` + consumer group дают durable лог событий и fan-out |
| Postgres + PostGIS | запросы «где был в 15:00», полилинии по дню, фильтры по радиусу — без ручного haversine |
| Presence в памяти | online = открытый WS; это единственный процесс, переживать рестарт ему нечем |
| Политика — один документ | версия растёт на каждое изменение, child применяет полностью, без диффов |

## Схема данных

- `devices` — устройство, токен (32 байта), батарея, DO-статус, `last_seen_at`.
- `policies` — `version`, `install_blocked`, `approve_until`, `reset_time` (время сброса суток).
- `app_rules` — на пакет: `mode` (BLOCK/LIMIT/FREE), `daily_minutes`, `bonus_minutes` + `bonus_date`.
- `installed_apps` — присланный ребёнком список (для экрана родителя и лаунчера).
- `app_usage` — `(device, date, package) -> used_seconds`, upsert из отчёта child.
- `requests` — INSTALL/TIME, статус PENDING/APPROVED/REJECTED/AUTO.
- `geo_points` — `geography(Point,4326)` (generated column) + GiST-индекс; retention 30 дней.
- `alerts` — SOS, `acked_at`.
- `events` — аудит (append-only), отдаётся в API `/events`.

## Ключевые правила

1. **Сутки** считаются от `reset_time` на устройстве ребёнка; сервер берёт дату из последнего отчёта usage (`latestUsageDate`), поэтому бонусы не «переезжают» через полночь.
2. **Авто-грант**: запрос времени ≤ 30 мин одобряется сразу (`status=AUTO`), родителю уходит событие `request.granted`. Больше 30 — `PENDING`.
3. **Окно установки**: `approve_until = now + TTL`. Эффективная блокировка = `install_blocked && now >= approve_until`; child проверяет сам каждые 60 с, сервер — при сборке политики.
4. **Дебаунс гео** в два слоя: child отправляет при сдвиге > 50 м или > 10 мин; сервер отбрасывает точку ближе 20 м и моложе 5 мин.
5. **Fan-out событий**: любая запись в состояние ⇒ `publish()` в `pc:events`; консьюмер группы `api-notify` собирает свежий `DeviceView` и рассылает его родительским сокетам. Родитель на коннекте получает полный `snapshot`, поэтому потеря события не критична.
6. **Изоляция**: REST под `/api` требует `X-Parent-Token` (кроме `/api/pair/claim`); WS child — токен устройства, WS parent — токен родителя.

## Развёртывание

`docker compose up -d --build` — три сервиса (`api`, `db`, `redis`), порт 8080.
Перед деплоем: свой `PARENT_TOKEN`, TLS-терминация (Caddy/nginx) и WSS — токены идут в query string WS.
