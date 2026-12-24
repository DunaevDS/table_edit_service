# table_edit_service

Мини-сервис совместного редактирования таблицы: Spring Boot 4.2, WebSocket, PostgreSQL, Redis pub/sub, OAuth2.

## Что умеет

* Таблица → строки → ячейки; у таблицы монотонно растущая версия.
* Правка ячейки приходит по WebSocket с `baseVersion`; сервер применяет её, увеличивает
  версию и рассылает всем подписчикам таблицы.
* Конфликт разрешается по версии с устойчивым тай-брейком
  `(baseVersion, clientTs, actor)`; автор проигравшей правки получает актуальное значение.
* Рассылка между экземплярами — Redis pub/sub, поэтому схема работает на нескольких подах.
* Догон состояния после переподключения: подписка с `lastKnownVersion` отдаёт снапшот
  актуальной версии и пропущенные события.
* OAuth2: ресурс-сервер с JWT (внешний IdP) или встроенный authorization server в профиле `dev`.

Полный контракт — [docs/SPEC.md](docs/SPEC.md).

## Архитектура

```
клиент ──WS──> [pod A: TableWebSocketHandler → TableEditService → PostgreSQL]
                          │ after commit
                          └─> Redis канал "table-edit:events"
                                     │
                       ┌─────────────┴─────────────┐
                       ▼                           ▼
                [pod A: WsBroadcastListener]  [pod B: WsBroadcastListener]
```

* PostgreSQL — источник истины. Правки одной таблицы сериализуются пессимистичной
  блокировкой строки `table_doc` (`SELECT ... FOR UPDATE`), поэтому версия монотонна
  и не зависит от количества подов.
* Redis не хранит состояние: только доставляет события между подами. Каждый под,
  включая инициатора, рассылает `update` своим клиентам — один путь рассылки,
  без двойных отправок.
* `table_event` — журнал версий для догона (`/snapshot?sinceVersion=N` и WS-подписка).

## Разрешение конфликтов

Ключ правки: `(baseVersion, clientTs, actor)`, сравнение лексикографическое.

* Правка применяется, если её ключ больше ключа последней применённой правки ячейки.
* Иначе автору возвращается `conflict` с актуальным значением и текущей версией.
* Итоговое состояние не зависит от порядка прихода правок: при одинаковой базовой
  версии побеждает больший `clientTs`, при равенстве — больший `actor`.
  Если проигравшая правка пришла первой, она применяется и затем перекрывается
  победителем — версия растёт на каждое применение, значение сходится к победителю.

Клиент обязан игнорировать `update` с `cell.editVersion`, не большей уже известной:
публикации от разных подов могут прийти в произвольном порядке.

## Запуск

### Вариант 1: docker compose (Postgres + Redis + два пода)

```bash
docker compose up --build
# http://localhost:8080 и http://localhost:8081 — два "пода" с общим Postgres и Redis
```

### Вариант 2: локально

```bash
docker compose up -d postgres redis
./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
```

Профиль `dev` поднимает встроенный OAuth2 authorization server (in-memory RSA-ключи,
пользователь `demo/demo`, клиент `table-edit-client/secret`).

Токен для демо-страницы (`http://localhost:8080/index.html`):

```bash
curl -s -u table-edit-client:secret \
  -d 'grant_type=client_credentials&scope=table.read table.write' \
  http://localhost:8080/oauth2/token
```

### Внешний IdP

```bash
export OAUTH2_ISSUER_URI=https://keycloak.example/realms/tables
# профиль dev не нужен: JWT валидируется по issuer
```

## REST

```bash
TOKEN=...                                   # access_token
curl -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"name":"Demo","rows":3,"columns":["c1","c2"]}' http://localhost:8080/api/tables

curl -H "Authorization: Bearer $TOKEN" http://localhost:8080/api/tables/<id>
curl -H "Authorization: Bearer $TOKEN" 'http://localhost:8080/api/tables/<id>/snapshot?sinceVersion=5'
curl -H "Authorization: Bearer $TOKEN" http://localhost:8080/api/me
```

## WebSocket

`ws://localhost:8080/ws/tables?access_token=<jwt>` (или заголовок `Authorization: Bearer`).

```jsonc
// → подписка с догоном
{"type":"subscribe","tableId":"<uuid>","lastKnownVersion":5}
// → правка
{"type":"edit","editId":"<uuid>","tableId":"<uuid>","rowId":"<uuid>","column":"c1",
 "value":"x","baseVersion":5,"clientTs":1765000000000}
```

Сервер шлёт `hello`, `subscribed`, `snapshot`, `update` (всем подписчикам),
`result`/`conflict` (автору правки), `error`, `pong`. Поля — в [docs/SPEC.md](docs/SPEC.md).

## Тесты

```bash
./mvnw test
```

## Ограничения

* Нет ACL на уровне таблиц: любой аутентифицированный пользователь может читать и
  править любую таблицу.
* `editId` не используется для дедупликации повторно отправленных правок.
* Redis pub/sub не гарантирует доставку: после сбоя `PUBLISH` или разрыва подписки
  клиент восстанавливается снапшотом по `lastKnownVersion` (журнал `table_event`
  хранит последние `app.events.retention-per-table` версий). Outbox нет.
* Встроенный dev authorization server генерирует RSA-ключи при старте пода: в
  `docker compose` (два пода) токен одного пода не валиден на другом — для
  настоящего кластера нужен внешний IdP (`OAUTH2_ISSUER_URI`).
* Схема создаётся идемпотентным `schema.sql`, миграций Flyway нет.
* При одинаковом ключе правки (один `actor`, одинаковые `baseVersion` и `clientTs`)
  побеждает пришедшая первой — поле `editId` в ключ не входит.
* Медленный клиент изолирован очередью и виртуальным потоком отправки; при
  переполнении очереди (`app.ws.max-pending-messages`) или превышении размера
  снапшота (`app.ws.max-snapshot-bytes`) подписка/сессия отклоняется — клиенту
  нужно переподключиться. JWT обязан содержать `exp`.
