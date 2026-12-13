"""Создание списка объектов Kubernetes для профиля Minikube rack08."""
import json
import os

resources = []
namespace = "rack08"
resources.append(dict(apiVersion="v1", kind="Namespace", metadata=dict(name=namespace)))
resources.append(dict(apiVersion="v1", kind="Secret", metadata=dict(name="credentials", namespace=namespace),
                      stringData={"bus": os.getenv("BUS_PASSWORD", "practice-bus"),
                                  "auth": os.getenv("DISPATCH_SECRET", "practice-console")}))


def secret(name, key):
    return dict(name=name, valueFrom=dict(secretKeyRef=dict(name="credentials", key=key)))


def component(name, image, ports, env=(), storage=None):
    labels = dict(app=name)
    meta = dict(name=name, namespace=namespace, labels=labels)
    resources.append(dict(apiVersion="v1", kind="Service", metadata=meta,
                          spec=dict(selector=labels, ports=[dict(name="port-"+str(p), port=p) for p in ports])))
    probe = dict(tcpSocket=dict(port=5672)) if name=="broker" else dict(httpGet=dict(
        path="/actuator/health", port=8080))
    container = dict(name=name, image=image, imagePullPolicy="Never", env=list(env),
                     readinessProbe=dict(**probe, periodSeconds=4, timeoutSeconds=3),
                     resources=dict(requests=dict(cpu="100m", memory="160Mi")))
    pod = dict(containers=[container], enableServiceLinks=False, hostname=name)
    if storage:
        resources.append(dict(apiVersion="v1", kind="PersistentVolumeClaim", metadata=meta,
                              spec=dict(accessModes=["ReadWriteOnce"],resources=dict(requests=dict(storage="512Mi")))))
        pod["volumes"] = [dict(name="data",persistentVolumeClaim=dict(claimName=name))]
        container["volumeMounts"] = [dict(name="data",mountPath=storage)]
    if name not in ("config","identity","broker"):
        pod["initContainers"] = [dict(name="config-ready",image=image,imagePullPolicy="Never",
            command=["sh","-c","until wget -qO- http://config:8080/actuator/health | grep -q UP; do sleep 2; done"])]
    resources.append(dict(apiVersion="apps/v1", kind="Deployment",metadata=meta,
        spec=dict(replicas=1, strategy=dict(type="Recreate"), selector=dict(matchLabels=labels),
                  template=dict(metadata=dict(labels=labels), spec=pod))))


component("broker", "rabbitmq:4-management-alpine", [5672,15672],
          [dict(name="RABBITMQ_DEFAULT_USER",value="rack"),secret("RABBITMQ_DEFAULT_PASS","bus"),
           dict(name="RABBITMQ_SERVER_ADDITIONAL_ERL_ARGS",value="+S 2:2")], "/var/lib/rabbitmq")
for service in ["identity","config","stock-a","stock-b","orders","delivery","gateway"]:
    module = "supplier" if service.startswith("stock") else service
    env = []
    if module in ("orders","delivery"):
        env.append(secret("SPRING_RABBITMQ_PASSWORD","bus"))
    if module == "identity":
        env.append(secret("DISPATCH_SECRET","auth"))
    component(service, "rack08-"+module+":local", [8080],env,
              "/data" if module in ("supplier","orders","delivery") else None)
print(json.dumps(dict(apiVersion="v1",kind="List",items=resources), ensure_ascii=False, indent=2))
