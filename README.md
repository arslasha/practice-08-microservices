# Практическая работа №8 · Поставка серверного оборудования

Арслан Хисамутдинов · Java 21 · Spring Boot 3.4.1 · Spring Cloud 2024.0.0

Диспетчер заказывает серверы по артикулу, получает номер заказа и подписывается на ход доставки. Адрес хранится в заказе и передаётся по отдельному внутреннему HTTP-запросу. Через брокер проходят идентификаторы и изменения состояния.

[Отчёт в Word](Практика_08_Хисамутдинов_А.docx) · [Отчёт в Markdown](REPORT-08.md) · [Протоколы запуска](evidence/) · [Снимки](screenshots/) · [Сценарий проверки](demo.py)

## Запуск

Нужны Docker с Compose v2 и свободный порт 8188. При первой сборке требуется доступ к Docker Hub и Maven Central. Из корня проекта выполните

```sh
docker compose up --build --wait
docker compose ps
python3 demo.py
```

Команда `docker compose up` также запускает проект. При работе на переднем плане дождитесь готовности контейнеров и выполняйте проверку в другом терминале. В контейнерах запускаются все процессы, включая четыре экземпляра файловой H2. При наличии локального JDK 21 и Maven 3.9 можно заранее выполнить `mvn package` и затем `ARTIFACTS=local docker compose up --build --wait`.

**Демонстрация изменяет состояние стенда.** Скрипт использует Python 3 без дополнительных пакетов. Он создаёт заказы, проверяет 401, полученный JWT, ответы двух копий каталога, цену, доставку и SSE. Затем повторяет событие через RabbitMQ, останавливает stock-a и stock-b, проверяет 503 и запускает их снова. Новый заказ подтверждает восстановление. Скрипт записывает результаты в evidence. Для пересъёмки протоколов предусмотрена команда `./tools/capture.sh` (Chrome, Node.js 22 или новее, путь к браузеру задаёт CHROME). Она открывает локальное представление записанных результатов в Chrome и сохраняет PNG.

По завершении воспользуйтесь `docker compose down`. Именованные тома сохранятся. Следующие номера заказов могут отличаться от снимков.

## Архитектура

![Внешний шлюз, каталог, заказы, доставка, хранилища и обмен через RabbitMQ](architecture.png)

Внешние маршруты бизнес-сервисов начинаются с /api. Порт опубликован только у [Gateway](gateway/). Traefik для одной точки входа не требуется.

| Компонент | Ответственность и данные |
|---|---|
| [Identity](identity/) | OAuth2 Client Credentials, выпуск JWT на 10 минут, область доступа dispatch |
| [Config](config/) | Spring Cloud Config Server. JGit создаёт локальную ветку main из [настроек](settings/). Версия коммита видна в журналах клиентов |
| [Supplier](supplier/) | Две читающие копии каталога stock-a и stock-b, у каждой своя H2 с одинаковыми исходными данными |
| [Orders](orders/) | WebFlux, проверка товара через WebClient, таблицы purchase, history и outbox, SSE |
| [Delivery](delivery/) | Получение адреса через OpenFeign, таблицы shipment и outbox, контроль этапов |
| [Messaging](messaging/) | Общая библиотека типов сообщений, очередей и издателя. Каждая копия издателя использует локальную БД своего процесса |
| RabbitMQ | Очереди rack.requested, rack.progress и rack.failed, отдельный том |

SimpleDiscoveryClient получает список двух экземпляров catalog из Git-конфигурации. Spring Cloud LoadBalancer выбирает экземпляр в шлюзе и в WebClient. Имена разрешаются через внутренний DNS. Это статический список без самостоятельной регистрации новых узлов. После правок в settings пересоберите образы и перезапустите клиентов конфигурации.

## Ручная проверка API

Для учебного стенда заданы локальные значения DISPATCH_SECRET и BUS_PASSWORD. Перед запуском их можно переопределить в окружении Compose и demo.py. Не используйте демонстрационные значения за пределами локальной машины. Без токена бизнес-маршруты возвращают 401.

```sh
base=http://127.0.0.1:8188
token=$(curl -fsS -u "dispatcher:${DISPATCH_SECRET:-practice-console}" \
  -d 'grant_type=client_credentials&scope=dispatch' "$base/oauth2/token" |
  python3 -c 'import json,sys; print(json.load(sys.stdin)["access_token"])')
auth="Authorization: Bearer $token"
curl -i -H "$auth" "$base/api/suppliers/RACK-1U"
curl -i -H "$auth" -H 'X-Request-ID: rack-check' -H 'Content-Type: application/json' \
  -d '{"sku":"RACK-1U","quantity":2,"address":"Москва, пр-т Вернадского, 78"}' "$base/api/orders"
```

Подставьте полученный id. Выполните в том же терминале

```sh
id=501
curl -sS -H "$auth" "$base/api/orders/$id"
curl -sS -H "$auth" "$base/api/deliveries/$id"
curl -sSN -H "$auth" -H 'Accept: text/event-stream' "$base/api/orders/$id/events" &
stream=$!
for stage in SORTING_HUB IN_TRANSIT DELIVERED_SUCCESS; do
  sleep 1
  curl -fsS -X PUT -H "$auth" -H 'Content-Type: application/json' \
    -d "{\"stage\":\"$stage\"}" "$base/api/deliveries/$id"
done
wait "$stream"
docker compose logs --no-color | grep rack-check
docker compose exec broker rabbitmqctl list_queues name messages consumers
```

После 201 создание доставки выполняется асинхронно. Если первый GET доставки вернул 404, дождитесь DELIVERY_CREATED. SSE читает историю с нулевой версии или после указанного Last-Event-ID. Локальный JDBC выполняется через boundedElastic в реактивных обработчиках Orders. Интервал опроса истории составляет 200 мс.

## Отказы и границы гарантий

- Ошибочный ввод даёт 400, неизвестный артикул — 404, превышение доступного количества или запрещённый переход — 409. Проверка наличия не резервирует остаток.
- GET каталога ограничен 1,2 с на попытку. При тайм-ауте, сетевой ошибке или 5xx допускается один повтор спустя 150 мс. Resilience4j учитывает последние четыре логические операции, минимум две. При доле ошибок от 50 % цепь открывается на пять секунд. Для проверки восстановления разрешён один запрос. POST автоматически не повторяется.
- Заказ и исходящее событие записываются одной транзакцией. Издатель ждёт publisher confirm и проверяет возврат немаршрутизируемого сообщения. При сбое запись остаётся в outbox. Повтор возможен между подтверждением и удалением. Первичный ключ shipment.order_id защищает от дубликатов, а история использует пару (order_id, revision).
- После четырёх неудачных попыток обработки сообщение попадает в rack.failed. Для таких сообщений требуется отдельный разбор. Файловые H2 не рассчитаны на совместную запись нескольких экземпляров.
- Локальная диагностика — `docker compose ps`, `docker compose logs orders delivery` и `curl http://127.0.0.1:8188/actuator/health`. Последняя команда показывает только состояние шлюза.

## Тестирование и Minikube

Команда `mvn test` выполняет семь проверок в модулях orders и delivery. Протоколы находятся в [tests.txt](evidence/tests.txt). Для локального Kubernetes предусмотрены [генератор объектов](k8s/deploy.py) и [скрипт развёртывания](k8s/start.sh). После сборки образов Compose остановите этот стенд, чтобы освободить память. Для альтернативного запуска нужны Minikube с драйвером Docker и kubectl.

```sh
docker compose down
./k8s/start.sh
kubectl --context=rack08 -n rack08 port-forward service/gateway 8188:8080
```

В другом терминале используйте ручные HTTP-запросы выше. Скрипт demo.py предназначен именно для Compose. Для остановки кластера выполните `minikube stop -p rack08`.
