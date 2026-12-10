# Протокол

Клиенты: `child` (DPC на телефоне ребёнка) и `parent` (приложение родителя).
Действия родителя — REST, живые данные — WebSocket.

## Сущности

```jsonc
Policy {                        // полная замена политики на устройстве
  type: "policy",
  version: number,              // растёт на каждое изменение
  installBlocked: boolean,      // уже с учётом окна approve_until
  approveUntilEpochMs: number,
  resetTime: "04:00",           // граница суток для лимитов и бонусов
  apps: [{ package, label, mode: "BLOCK"|"LIMIT"|"FREE", dailyMinutes, bonusMinutes, bonusDate }]
}

DeviceView {                    // всё, что видит экран родителя
  id, name, online, lastSeenMs, batteryPct, isDeviceOwner, model, androidVersion, appVersion,
  policy: Policy,
  usage: { date, apps: [{ package, label, usedSeconds }] },
  location: { lat, lon, accuracyM, provider, timestampMs, batteryPct } | null,
  apps: [{ package, label, system }],
  requests: [{ id, kind: "INSTALL"|"TIME", package, label, minutes, message }],   // только PENDING
  alerts: [{ id, kind, message }]                                                // только не подтверждённые
}
```

## Пара (pairing)

1. Родитель: `POST /api/pair/start` → `{ code: "123456", expiresInSeconds: 600 }` (код одноразовый).
2. Ребёнок: `POST /api/pair/claim { code, name, model, androidVersion, appVersion }` → `{ deviceId, token }`.
3. Ребёнок хранит `deviceId` + `token` и открывает `wss://<host>/ws/child?token=<token>`.

## Child WebSocket

От ребёнка:

| type | payload | когда |
|---|---|---|
| `hello` | `state`, `apps` | сразу после подключения |
| `state` | `state` | каждые 60 с |
| `usage` | `usage.date`, `usage.apps[].usedSeconds` | каждые 5 мин, после разблокировки, по команде `sync` |
| `apps` | `apps` | после установки/удаления |
| `location` | `location` | при сдвиге > 50 м или > 10 мин, по команде |
| `request` | `request { id, kind, package, label, minutes, message }` | запрос времени / установки |
| `alert` | `alert { id, kind: "SOS", message }` | кнопка помощи |
| `policyAck` | — | после применения политики |

`state` = `{ batteryPct, isDeviceOwner, model, androidVersion, appVersion }`.

От сервера:

| type | payload |
|---|---|
| `policy` | `Policy` — применять целиком |
| `command` | `cmd: "sync" \| "location"` |
| `requestDecided` | `id`, `status`, `approveUntilEpochMs?` |

## Parent API

`X-Parent-Token: <PARENT_TOKEN>` на всех `/api/*`, кроме `/api/pair/claim`.

| Метод | Путь | Назначение |
|---|---|---|
| POST | `/api/pair/start` | код пары |
| GET | `/api/devices` | `DeviceView[]` |
| GET | `/api/devices/:id` | `DeviceView` |
| PUT | `/api/devices/:id/policy` | `{ installBlocked?, resetTime?, apps?: [{package,label,mode,dailyMinutes}] }` — `apps` заменяет набор правил |
| POST | `/api/devices/:id/approve` | `{ minutes? }` — окно установки |
| POST | `/api/devices/:id/requests/:requestId/decide` | `{ approve, minutes? }` |
| POST | `/api/devices/:id/command` | `{ cmd: "location" \| "sync" }` |
| POST | `/api/devices/:id/alerts/:alertId/ack` | подтвердить тревогу |
| GET | `/api/devices/:id/geo?fromMs&toMs&limit` | точки за интервал (по умолчанию сутки, до 5000) |
| GET | `/api/devices/:id/geo/days?days` | агрегат по дням: `{ date, points, firstMs, lastMs }` |
| GET | `/api/devices/:id/usage/days?limit` | `{ date, totalSeconds }` |
| GET | `/api/devices/:id/requests` | все запросы (история) |
| GET | `/api/devices/:id/events?limit` | аудит-лог |

## Parent WebSocket `/ws/parent?token=`

| type | payload |
|---|---|
| `snapshot` | `devices: DeviceView[]` — при подключении |
| `update` | `device: DeviceView` — на любое изменение состояния |

## Особенности

- **Бонусное время.** `bonusMinutes` живёт до смены `bonusDate`; ребёнок применяет бонус только если `bonusDate` совпадает с текущими сутками (от `resetTime`).
- **Авто-грант.** `minutes <= 30` → сервер сам добавляет бонус, статус запроса `AUTO`, родителю приходит событие. Больше — `PENDING`.
- **Окно установки.** Пока `now < approveUntilEpochMs`, `installBlocked=false`. Истекло — ребёнок снова включает `DISALLOW_INSTALL_APPS` сам.
- **Дебаунс гео.** Сервер отбрасывает точку, если она ближе 20 м и моложе 5 мин от предыдущей.
- **online** = открытый WS ребёнка; `lastSeenMs` обновляется на любом сообщении.
