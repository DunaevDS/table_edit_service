# Table Edit Service — техническая спецификация

Реализация: Spring Boot 4.2.0, Java 21, PostgreSQL, Redis pub/sub, WebSocket, OAuth2.

## 1. Цель и границы

Мини-сервис совместного редактирования одной таблицы несколькими клиентами.
Клиенты подключаются по WebSocket, получают снапшот, отправляют правки ячеек с
базовой версией таблицы. Сервер применяет правку, увеличивает монотонную версию
таблицы, рассылает изменение всем подписчикам таблицы — на всех подах через
Redis pub/sub. Проигравший конфликт автор получает актуальное значение ячейки.

Вне границ (осознанно): ACL на уровне таблиц, история ревизий для UI,
дедупликация повторно отправленных правок (`editId` только эхо), миграции
Flyway (используется идемпотентный `schema.sql`).

## 2. Компоненты

```
клиент ──WS──> [pod A: handler → TableEditService → PostgreSQL]
                        │ after commit
                        └─> Redis channel "table-edit:events"
                                   │
                     ┌─────────────┴─────────────┐
                     ▼                           ▼
              [pod A: listener → WS clients]  [pod B: listener → WS clients]
```

* PostgreSQL — единственный источник истины. Версия таблицы монотонна и
  увеличивается ровно на 1 при каждой применённой правке.
* Redis pub/sub — транспорт между подами. Локальный под тоже получает своё
  сообщение из Redis (единый путь рассылки, без «двойной» отправки).
* WebSocket — транспорт клиентов.

## 3. Схема данных

См. `src/main/resources/schema.sql`. Ключевые таблицы:

* `table_doc(id, name, column_keys, version, created_at, updated_at)`
* `table_row(id, table_id, row_index)`
* `table_cell(id, row_id, col_key, cell_value, edit_base_version, edit_ts, edit_actor, edit_version)`
* `table_event(id identity, table_id, version, event_type, payload, created_at)` —
  журнал для догона после переподключения.

## 4. Разрешение конфликтов

Ключ порядка правки (**ordering key**):

```
K = (baseVersion: long, clientTs: long, actor: String)
```

Сравнение — лексикографическое: сначала `baseVersion`, затем `clientTs`, затем
`actor` (`String.compareTo`, без локали). Ключ детерминирован и не зависит от
порядка поступления правок или от пода, поэтому все узлы принимают одно и то же
решение.

В ячейке хранится ключ последней применённой правки
(`edit_base_version`, `edit_ts`, `edit_actor`).

Алгоритм применения (`TableEditService.apply`, одна транзакция):

1. `SELECT ... FOR UPDATE` строки `table_doc` (пессимистичная блокировка) —
   сериализует правки одной таблицы на всех подах.
2. `baseVersion > table.version` → отказ `FUTURE_BASE_VERSION` (без изменений).
3. Ячейка/строка не найдены или строка не принадлежит таблице → `CELL_NOT_FOUND`.
4. `candidate = (baseVersion, clientTs, actor)`,
   `current = (edit_base_version, edit_ts, edit_actor)`.
5. `candidate > current` → **применить**: записать значение и ключ, `version+1`,
   `updated_at=now()`, вставить событие `cell_updated`, опубликовать в шину после
   коммита. Результат — `APPLIED` с новой версией и состоянием ячейки.
6. Иначе → **конфликт**: состояние не меняется, автору возвращается актуальное
   значение ячейки, текущая версия и причина
   (`LOST_TIEBREAK` если `baseVersion == edit_base_version`, иначе
   `STALE_BASE_VERSION`). Рассылки нет.

Свойства, на которые опираются тесты:

* при равных `baseVersion` побеждает больший `clientTs`, при равенстве — больший
  `actor`; проигравший не меняет состояние;
* при полном совпадении ключа (тот же `actor`, тот же `clientTs`, та же
  `baseVersion`) вторая правка не применяется: остаётся значение первой
  (ключ намеренно не включает `editId`, чтобы повторная отправка той же правки
  была идемпотентной по состоянию);
* монотонность: `version` строго растёт на 1 на каждую применённую правку;
* идемпотентность по состоянию: повторная отправка проигравшей правки снова
  получает конфликт и то же актуальное значение.

Порядок прихода правок влияет на число применений (одно или два) и на то,
получит ли проигравший `conflict` или `update`, но не на итоговое значение
ячейки, если ключи различны: оно соответствует максимальному ключу. При полном
совпадении ключей (один и тот же `actor`, одинаковые `baseVersion` и `clientTs`)
остаётся значение первой применённой правки — это вырожденный случай, сходимость
по максимуму ключа на него не распространяется.

## 5. WebSocket

Эндпоинт: `GET /ws/tables` (upgrade). Аутентификация — OAuth2 JWT.

Токен передаётся в `Authorization: Bearer <jwt>` либо, для браузеров, в query
параметре `access_token` (только для путей `/ws/**`).

### 5.1 Клиент → сервер

```json
{"type":"subscribe","tableId":"<uuid>","lastKnownVersion":12}
{"type":"unsubscribe","tableId":"<uuid>"}
{"type":"edit","editId":"<opaque-string>","tableId":"<uuid>","rowId":"<uuid>","column":"c1","value":"x","baseVersion":12,"clientTs":1700000000000}
{"type":"ping"}
```

`column` должен входить в `column_keys` таблицы (иначе `UNKNOWN_COLUMN`).
`value` — не длиннее 20000 символов. `clientTs` — миллисекунды эпохи, задаёт
клиент (логические часы), сервер не перезаписывает его своим временем.

### 5.2 Сервер → клиент

```json
{"type":"hello","sessionId":"...","nodeId":"pod-1","actor":"alice"}
{"type":"subscribed","tableId":"...","fromVersion":12,"version":13,"missedEvents":1}
{"type":"snapshot","tableId":"...","version":13,"columns":["c1","c2"],
 "rows":[{"rowId":"...","rowIndex":0}],
 "cells":[{"rowId":"...","column":"c1","value":"v","editBaseVersion":12,
           "editTs":1700000000000,"editActor":"alice","editVersion":13}],
 "events":[{"version":13,"eventType":"cell_updated","actor":"alice","editId":"..."}]}
{"type":"update","tableId":"...","version":13,
 "cell":{"rowId":"...","column":"c1","value":"v","editBaseVersion":12,
         "editTs":1700000000000,"editActor":"alice","editVersion":13},
 "editId":"...","actor":"alice","nodeId":"pod-1"}
{"type":"result","editId":"...","applied":true,"version":13,"cell":{...}}
{"type":"conflict","editId":"...","version":13,"cell":{...},
 "reason":"LOST_TIEBREAK","yourBaseVersion":12}
{"type":"error","code":"UNKNOWN_COLUMN","message":"..."}
{"type":"pong"}
```

Семантика:

* `update` — broadcast из шины (в том числе своему же поду): получают все
  подписчики таблицы.
* `result` — прямой ответ автору правки (пришла ли правка); при конфликте вместо
  него приходит `conflict` с актуальным значением. Автор, подписанный на таблицу,
  может получить `update` раньше `result` или `conflict`: публикация в шину
  происходит в момент коммита транзакции.
* `snapshot` — догон: если `lastKnownVersion` совпадает с текущей версией,
  снапшот не отправляется; иначе отправляется полный снапшот (авторитетное
  состояние) и события после `lastKnownVersion` (до `app.events.replay-limit`).
  Если `lastKnownVersion > version` — `error` `CLIENT_AHEAD`, затем снапшот.
* Отправка в каждую сессию — через ограниченную очередь (`app.ws.max-pending-messages`):
  медленный клиент не задерживает остальных; при переполнении очереди сессия
  закрывается. Клиент после переподключения догоняет состояние снапшотом.
* JWT проверяется при handshake; если срок действия токена истёк, открытая сессия
  закрывается (`POLICY_VIOLATION`), входящие правки от неё не принимаются.
* Автор правки не может её подделать: `actor` берётся только из JWT (`sub`,
  иначе `client_id`); поле `actor` в сообщении `edit` игнорируется.

## 6. REST API

Все эндпоинты требуют JWT (кроме `/actuator/health`, статики и OAuth2-эндпоинтов).

* `POST /api/tables` — `{"name":"Demo","rows":3,"columns":["c1","c2"]}` →
  `201` снапшот новой таблицы (version=0), строки и пустые ячейки созданы.
  Ограничения: `rows` 1..500, столбцов 1..50, `rows * columns <= 5000`.
  `editId` — непрозрачная строка до 128 символов.
* `GET /api/tables/{id}` — снапшот.
* `GET /api/tables/{id}/snapshot?sinceVersion=0` — снапшот + события после версии.
* `GET /api/me` — `{"subject":"alice","scopes":["..."]}`.

Ошибки: `404` — таблица не найдена, `400` — невалидный запрос.

## 7. OAuth2

* Основной режим — **resource server**: JWT валидируется по `app.security.issuer-uri`
  (Keycloak и т.п.). `sub` → `actor`; если `sub` пуст, используется `client_id`.
  JWT обязан содержать `exp`. Если задано `app.security.audience`, токен обязан
  содержать `aud` с этим значением.
* Профиль `dev` **и** свойство `app.security.embedded-auth-server=true` поднимают
  встроенный Spring Authorization Server: клиент `table-edit-client`
  (`client_credentials` + `authorization_code` с PKCE, redirect
  `http://127.0.0.1:8080/callback`, секрет `secret`), пользователь `demo/demo`,
  эфемерная RSA-пара в памяти. `JwtDecoder` ресурс-сервера строится из того же
  `JWKSource`, без самовызова по HTTP. При заданном `app.security.audience`
  встроенный сервер кладёт это значение в `aud` выпускаемых access token.
* Тесты передают собственный `JwtDecoder`/`JwtEncoder` (локальный RSA), поэтому
  IdP не нужен.

Внимание: встроенный authorization server генерирует RSA-пару при старте пода,
поэтому в многоподовой конфигурации `dev` токен одного пода не пройдёт проверку
на другом (ключи разные). Для нескольких подов используйте внешний IdP или берите
токен с того пода, к которому подключаетесь.

## 8. Конфигурация

См. `application.properties`. Значимые ключи: `app.cluster.bus` (`redis` |
`inmemory`), `app.cluster.node-id`, `app.ws.allowed-origins`,
`app.ws.max-pending-messages`, `app.ws.max-snapshot-bytes`,
`app.ws.expired-session-sweep-ms`, `app.events.replay-limit`,
`app.events.retention-per-table`, `app.security.issuer-uri`,
`app.security.audience`, `app.security.embedded-auth-server`.

## 9. Ограничения надёжности

* Redis pub/sub не гарантирует доставку: при сбое `PUBLISH` после коммита или при
  разрыве подписки уже подключённые клиенты не получат `update`; состояние
  восстанавливается снапшотом при следующей подписке/переподключении (журнал
  `table_event`). Outbox/повторная публикация не реализованы.
* Перегрузка обработчиков Redis применяет backpressure (`CallerRunsPolicy`), а не
  отбрасывает событие, но при остановленном/недоступном Redis доставка теряется —
  см. предыдущий пункт.
* Медленный клиент изолирован очередью на сессию (лимит `app.ws.max-pending-messages`)
  и отдельным виртуальным потоком отправки; при переполнении очереди сессия
  закрывается. Блокирующая запись в сокет не имеет отдельного watchdog-таймаута.
* Размер снапшота ограничен `app.ws.max-snapshot-bytes`: при превышении подписка
  отклоняется (`error` `SNAPSHOT_TOO_LARGE`), слоты очереди не занимаются.
* JWT обязан содержать `exp`; просроченные сессии закрываются при входящем
  сообщении, при попытке доставки и фоновой зачисткой (`app.ws.expired-session-sweep-ms`).
* Нет ACL на уровне таблиц; `editId` не используется для дедупликации.

## 9. Структура пакетов

```
ru.example.table_edit_service
├── config      WebSocketConfig, SecurityConfig, JwtConfig, EmbeddedAuthorizationServerConfig,
│               RedisBusConfig, InMemoryBusConfig, AppProperties
├── domain      TableEntity, RowEntity, CellEntity, EventEntity (JPA)
├── repository  TableRepository (findByIdWithLock), RowRepository, CellRepository, EventRepository
├── model       EditCommand, EditResult, CellState, TableSnapshot, EventView, OrderingKey
├── service     TableEditService (apply/snapshot/create), EditOrdering (компаратор ключей)
├── event       TableEvent, TableEventBus, RedisTableEventBus, InMemoryTableEventBus,
│               InMemoryBroker, AfterCommitPublisher
├── ws          TableWebSocketHandler, WsSessionRegistry, WsBroadcastListener, message records
└── api         TableController, dto, GlobalExceptionHandler
```

## 10. Требования к поведению (проверяются тестами)

1. Два клиента правят одну ячейку с одинаковым `baseVersion`:
   побеждает правка с большим ключом `(clientTs, actor)`, итоговое состояние
   у всех клиентов одинаково — значение победителя, версия монотонно растёт.
   Если проигравшая по ключу правка пришла второй — её автор получает
   `conflict` с актуальным значением. Если она пришла первой, она применяется,
   а затем перекрывается победителем (`version+2`); её автор видит актуальное
   значение в `update`. Порядок применения правок зависит от момента прихода,
   итоговое состояние — нет.
2. Правка со `baseVersion` ниже текущей, но с большим ключом, применяется
   (LWW при устойчивом порядке), версия растёт монотонно.
3. Переподключение с `lastKnownVersion`: клиент получает снапшот актуальной
   версии с пропущенными изменениями; при совпадении версии снапшот не приходит.
4. Событие, опубликованное в шину «другим подом», рассылается локальным
   подписчикам (fanout), а не только инициатору.
5. Без JWT: WS handshake отклоняется, REST отдаёт 401. С невалидным/просроченным
   JWT — тоже.
6. Ни одна правка не применяется без увеличения версии; версия не уменьшается.
7. Клиент обязан игнорировать `update` с `cell.editVersion`, не большей уже
   известной (включая равную): публикации из Redis от разных подов могут прийти
   в произвольном порядке, но состояние сходится к максимальной версии.
