"""Проверка локального стенда. Использует только стандартную библиотеку Python 3."""
import base64
import concurrent.futures
import json
import os
import subprocess
import time
import urllib.error
import urllib.request
from pathlib import Path

root = Path(__file__).resolve().parent
base = "http://127.0.0.1:8188"
run = "rack-" + str(int(time.time()))
draft = {"sku": "RACK-1U", "quantity": 2, "address": "Москва, пр-т Вернадского, 78"}
token = None
output = root / "evidence"
output.mkdir(exist_ok=True)


def save(name, lines):
    text = "\n".join(lines) + "\n"
    print(text, flush=True)
    (output / (name + ".txt")).write_text(text, encoding="utf-8")


def compose(*args):
    return subprocess.check_output(["docker", "compose", *args], cwd=root,
                                   text=True, timeout=100).strip()


def basic(user, password):
    return "Basic " + base64.b64encode(f"{user}:{password}".encode()).decode()


def request(method, path, body=None, status=200, trace=None):
    headers = {"X-Request-ID": trace or run + "-" + str(time.time_ns())}
    if token:
        headers["Authorization"] = "Bearer " + token
    data = None
    if path == "/oauth2/token":
        headers["Authorization"] = basic("dispatcher", os.getenv("DISPATCH_SECRET", "practice-console"))
        data = b"grant_type=client_credentials&scope=dispatch"
    elif body is not None:
        headers["Content-Type"] = "application/json"
        data = json.dumps(body).encode()
    req = urllib.request.Request(base + path, data=data, headers=headers, method=method)
    start = time.monotonic()
    try:
        res = urllib.request.urlopen(req, timeout=9)
    except urllib.error.HTTPError as error:
        res = error
    with res:
        raw = res.read()
        result = json.loads(raw) if raw else {}
    line = f"{method} {path}  →  HTTP {res.status}  ({(time.monotonic()-start)*1000:.0f} ms)"
    if res.status != status:
        raise RuntimeError(f"{line}: {result.get('message',result)}")
    return line, result


def pretty(data):
    return json.dumps(data, ensure_ascii=False, indent=2)


def events(order):
    url = f"/api/orders/{order}/events"
    req = urllib.request.Request(base+url, headers={"Authorization": "Bearer "+token,
                                                 "Accept": "text/event-stream"})
    start = time.monotonic()
    steps = []
    with urllib.request.urlopen(req, timeout=12) as res:
        lines = ["GET " + url, f"HTTP {res.status}   {res.headers['Content-Type']}", ""]
        for line in res:
            if line.startswith(b"data:"):
                item = json.loads(line[5:])
                lines.append(f"+{time.monotonic()-start:.3f} s   " + line.decode().strip())
                steps.append(item["stage"])
    assert steps == ["CREATED", "DELIVERY_CREATED", "SORTING_HUB", "IN_TRANSIT", "DELIVERED_SUCCESS"]
    save("04-sse", lines)


def repeat_event(order):
    # Повтор через HTTP API RabbitMQ из сети Compose. Наружу порт брокера не открыт.
    event = json.dumps({"orderId": order, "trace": run})
    msg = json.dumps({"properties": {"content_type": "text/plain", "content_encoding": "UTF-8"},
                      "routing_key": "rack.requested", "payload": event, "payload_encoding": "string"})
    auth = basic("rack", os.getenv("BUS_PASSWORD", "practice-bus"))
    result = compose("exec","-T","gateway","wget","-qO-","--header=Authorization: "+auth,
                     "--header=Content-Type: application/json","--post-data="+msg,
                     "http://broker:15672/api/exchanges/%2F/amq.default/publish")
    assert json.loads(result)["routed"]
    return result


def logs(*services):
    return compose("logs","--no-color","--no-log-prefix",*services).splitlines()


def check():
    global token
    containers = compose("ps","--format","{{.Name}}   {{.State}}   {{.Health}}")
    assert containers.count("healthy") == 8
    save("05-containers", ["$ docker compose ps", containers, "",
          request("GET", "/actuator/health")[0]])
    catalog = "/api/suppliers/RACK-1U"
    denied, _ = request("GET", catalog, status=401)
    auth, data = request("POST", "/oauth2/token")
    token = data["access_token"]
    first, a = request("GET", catalog)
    second, b = request("GET", catalog)
    assert a["replica"] != b["replica"]
    save("01-catalog", [denied,auth, "scope: "+data["scope"],first,pretty(a),second,"replica: "+b["replica"]])
    line, card = request("POST","/api/orders",draft,201,run)
    order = card["id"]
    assert card["total"] == 443000
    save("02-order", ["X-Request-ID: "+run, pretty(draft),line,pretty(card)])
    path = "/api/deliveries/" + str(order)
    with concurrent.futures.ThreadPoolExecutor(max_workers=1) as pool:
        stream = pool.submit(events, order)
        for _ in range(35):
            try:
                line, card = request("GET", path)
                break
            except RuntimeError as err:
                if "HTTP 404" not in str(err):
                    raise
                time.sleep(.25)
        else:
            raise TimeoutError("Не создана доставка")
        lines = [line,pretty(card)]
        for stage in ["SORTING_HUB","IN_TRANSIT","DELIVERED_SUCCESS"]:
            time.sleep(1)
            line, card = request("PUT",path,{"stage":stage})
            lines.append(line+"   "+card["stage"])
        save("03-route",lines)
        stream.result()
    routed = repeat_event(order)
    time.sleep(1)
    trace = [l for l in logs() if run in l and (run+"-") not in l]
    assert any("duplicate ignored" in l for l in trace), trace
    save("06-trace", ["X-Request-ID: "+run]+sorted(trace))
    queues = compose("exec","-T","broker","rabbitmqctl","list_queues","name","messages","consumers")
    line, same = request("GET",path)
    assert same == card
    save("07-broker", ["$ rabbitmqctl list_queues name messages consumers",queues,
          "RabbitMQ   POST /api/exchanges/%2F/amq.default/publish",routed,
          *[l for l in trace if "duplicate ignored" in l or "ACK queue" in l],line,pretty(same)])
    request("POST","/api/orders",dict(draft,quantity=99),409)
    request("POST","/api/orders",dict(draft,sku="ABSENT"),404)
    lines = ["$ docker compose stop stock-a stock-b"]
    try:
        compose("stop","stock-a","stock-b")
        for i in range(3):
            line, error = request("POST","/api/orders",draft,503)
            lines.append(line+"   "+error.get("message",""))
    finally:
        compose("start","stock-a","stock-b")
    lines.append("$ docker compose start stock-a stock-b")
    deadline = time.monotonic() + 85
    while time.monotonic() < deadline:
        health = compose("ps", "--format", "{{.Health}}", "stock-a", "stock-b")
        if health.splitlines() == ["healthy", "healthy"]:
            lines.append("stock-a, stock-b: healthy")
            break
        time.sleep(2)
    else:
        raise TimeoutError("Не все экземпляры каталога готовы")
    time.sleep(6)  # Ождать интервал открытой цепи перед новой пробой.
    line, new = request("POST","/api/orders",draft,201)
    lines += [line+"   order="+str(new["id"]),""]
    lines += [l for l in logs("orders") if "catalog breaker" in l or "retry trace="+run in l][-6:]
    save("08-recovery",lines)


if __name__ == "__main__":
    check()
