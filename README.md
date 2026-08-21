# DevOps Pipeline Dashboard

One page that answers "what is deployed, is it healthy, and did the last build
pass" — instead of opening Jenkins, `kubectl` and Docker Hub separately.

Point it at a Kubernetes cluster and it fills itself in: deployments, pods, pod
logs, nodes, events and real CPU/memory usage from metrics-server. Add a Jenkins
URL and a Docker Hub repository and the build history and image tags appear too.
With nothing configured it starts in demo mode and labels itself as such.

![stack](https://img.shields.io/badge/Spring%20Boot-3.3-6DB33F) ![java](https://img.shields.io/badge/Java-17-orange) ![k8s](https://img.shields.io/badge/Kubernetes-any%20cluster-326CE5)

---

## What it shows

| Panel | Source |
|---|---|
| Build success rate, durations, history | Jenkins REST API |
| Deployments, replicas, rollout state | Kubernetes `apps/v1` |
| Pods, restarts, CPU and memory | Kubernetes `core/v1` + `metrics.k8s.io` |
| Pod and deployment logs | Kubernetes `pods/log` |
| Nodes, capacity, readiness | Kubernetes `core/v1/nodes` |
| Events timeline | Kubernetes `core/v1/events` |
| Image tags and sizes | Docker Hub API |
| Alerts | Derived from the above (CrashLoopBackOff, ImagePullBackOff, OOMKilled, pending pods, restart counts, degraded deployments, NotReady nodes, failed builds) |

Access is split in two roles: developers read, admins can also resolve the
seeded demo alerts. Live alerts clear themselves when the condition goes away.

---

## Run it

### Locally, against your own cluster

```bash
mvn spring-boot:run
```

Open <http://localhost:8085>. Sign in with `admin@devops.com` / `admin123`
(change these before exposing the app anywhere).

The dashboard looks for a cluster in this order:

1. the connection the signed-in user saved on the **Connections** page
2. `k8s.api-url` + `k8s.token` (explicit configuration)
3. the in-cluster service account at `/var/run/secrets/kubernetes.io/serviceaccount`
4. `k8s.kubeconfig`, then `$KUBECONFIG`, then `~/.kube/config`

So on a laptop with a working `kubectl`, it connects with no configuration at all.

---

## Connecting your own cluster from the browser

Nothing has to be configured before startup. Sign in, open **Connections**, and
point the dashboard at what you actually run:

- **Kubernetes** — either an API server URL with a service account token, or a
  kubeconfig file you upload. Pods, logs, events and nodes come from it.
- **Jenkins** — URL, user and API token. Build history and failures come from it.
- **Docker Hub** — user and repositories, with an access token for private ones.

Each connection belongs to the account that created it, and each account sees its
own data: two developers signed into the same instance read their own clusters.
The connection marked *in use* is the one being read; **Test** checks it against
the real system and reports what came back.

A read-only token is enough:

```bash
kubectl create serviceaccount dashboard-reader -n devops
kubectl create clusterrole dashboard-reader \
  --verb=get,list --resource=pods,pods/log,deployments,nodes,namespaces,events
kubectl create clusterrolebinding dashboard-reader \
  --clusterrole=dashboard-reader --serviceaccount=devops:dashboard-reader
kubectl create token dashboard-reader -n devops --duration=8760h

# the API server URL for the form
kubectl config view --minify -o jsonpath='{.clusters[0].cluster.server}'
```

Tokens and uploaded kubeconfigs are encrypted with AES-GCM before they are
stored, using `APP_SECRET_KEY`. **Set it**, or a key is generated per run and
saved connections stop working after a restart — the Connections page says so
when that is the case:

```bash
export APP_SECRET_KEY=$(openssl rand -base64 32)
```

Kubeconfigs that authenticate through an external helper (the `exec` blocks EKS,
GKE and AKS write) cannot be used, because the dashboard will not run a binary
to get a credential. Use a service account token for those clusters.

### Live logs

The Logs button on any pod opens the log console. **Follow** streams new lines as
they are written, the equivalent of `kubectl logs -f`, over Server-Sent Events;
the container picker and tail size apply to both the one-shot read and the
stream. Errors, warnings and startup lines are highlighted, and the buffer is
capped so a chatty pod cannot grow the tab without limit.

### With Docker Compose

```bash
cp .env.example .env      # fill in what you use
docker compose up --build
```

### On Kubernetes

```bash
kubectl apply -f k8s/namespace.yaml
kubectl apply -f k8s/rbac.yaml          # ServiceAccount + Role, required for live data
kubectl apply -f k8s/secret.yaml
kubectl apply -f k8s/configmap.yaml
kubectl apply -f k8s/persistent-volume.yaml
kubectl apply -f k8s/persistent-volume-claim.yaml
kubectl apply -f k8s/mysql-deployment.yaml
kubectl apply -f k8s/mysql-service.yaml
kubectl apply -f k8s/dashboard-deployment.yaml
kubectl apply -f k8s/dashboard-service.yaml
kubectl apply -f k8s/ingress.yaml
```

Optional integrations come from a secret named `dashboard-integrations`:

```bash
kubectl create secret generic dashboard-integrations -n devops \
  --from-literal=JENKINS_URL=http://jenkins.example.com \
  --from-literal=JENKINS_USERNAME=admin \
  --from-literal=JENKINS_TOKEN=**** \
  --from-literal=JENKINS_JOB=devops-pipeline-dashboard-pipeline \
  --from-literal=DOCKER_USERNAME=your-dockerhub-user \
  --from-literal=DOCKER_REPOSITORY=devops-dashboard
```

---

## Configuration

Every property has an environment variable equivalent, so nothing needs to be
baked into the image.

### Kubernetes

| Property | Environment variable | Default | Notes |
|---|---|---|---|
| `k8s.enabled` | `K8S_ENABLED` | `true` | `false` turns the integration off |
| `k8s.api-url` | `K8S_API_URL` | — | e.g. `https://10.0.1.20:6443` |
| `k8s.token` | `K8S_TOKEN` | — | service account token |
| `k8s.token-file` | `K8S_TOKEN_FILE` | — | read the token from a file instead |
| `k8s.ca-cert-file` | `K8S_CA_CERT_FILE` | — | PEM CA bundle for the API server |
| `k8s.insecure-skip-tls-verify` | `K8S_INSECURE` | `false` | for self-signed labs only |
| `k8s.kubeconfig` | `K8S_KUBECONFIG` | — | explicit kubeconfig path |
| `k8s.context` | `K8S_CONTEXT` | current-context | pick a context from the kubeconfig |
| `k8s.namespace` | `K8S_NAMESPACE` | from the connection | `all` watches every namespace |
| `k8s.cache-ttl-seconds` | `K8S_CACHE_TTL` | `5` | API reads are cached this long |
| `k8s.log-tail-lines` | `K8S_LOG_TAIL` | `400` | lines pulled per log request |

Kubeconfig users may authenticate with a token, a username and password, or a
client certificate. `exec` and `auth-provider` blocks (the EKS/GKE/AKS helper
binaries) are not executed: for managed clusters, create a service account and
use `K8S_API_URL` + `K8S_TOKEN`.

Making a read-only token for a managed cluster:

```bash
kubectl apply -f k8s/rbac.yaml
kubectl create token dashboard-reader -n devops --duration=8760h
```

### Jenkins and Docker Hub

| Environment variable | Notes |
|---|---|
| `JENKINS_URL`, `JENKINS_USERNAME`, `JENKINS_TOKEN` | API token, not the password |
| `JENKINS_JOB` | comma separated; folders like `team/service` work. Empty reads every visible job |
| `JENKINS_MAX_BUILDS` | how many builds to keep on screen (default 20) |
| `DOCKER_USERNAME`, `DOCKER_REPOSITORY` | repository accepts a comma separated list |
| `DOCKER_TOKEN` | needed only for private repositories |

### Alert thresholds

`ALERT_RESTART_THRESHOLD` (default 3 restarts) and `ALERT_CPU_MILLIS`
(default 800m) decide when a pod raises a warning.

---

## HTTP API

The UI is a thin client over these endpoints; all of them require a session.

| Method | Path | Purpose |
|---|---|---|
| GET | `/api/overview?namespace=` | everything the dashboard renders, in one call |
| GET | `/api/cluster` | connection mode, version, node counts, namespaces |
| GET | `/api/namespaces`, `/api/nodes` | cluster inventory |
| GET | `/api/deployments`, `/api/pods`, `/api/pipelines`, `/api/images` | individual sections |
| GET | `/api/pods/{name}/logs?namespace=&container=&tail=&previous=` | pod logs, plus the pod's container names |
| GET | `/api/pods/{name}/logs/stream?namespace=&container=&tail=` | following log stream (Server-Sent Events: `line`, `end`, `error`) |
| GET | `/api/deployments/{name}/logs?namespace=` | logs of the first pod of a deployment |
| GET | `/api/connections` | the signed-in user's connections (never their secrets) |
| POST | `/api/connections` | add a cluster, Jenkins or registry connection |
| POST | `/api/connections/kubeconfig` | add a cluster by uploading a kubeconfig |
| PUT | `/api/connections/{id}` | edit one; a blank secret keeps the stored one |
| POST | `/api/connections/{id}/test` | check it against the real system |
| POST | `/api/connections/{id}/activate` | make it the one being read |
| DELETE | `/api/connections/{id}` | remove it |
| GET | `/api/alerts`, `/api/events`, `/api/stats` | derived views |
| POST | `/api/alerts/{id}/resolve` | resolve a demo alert (admin only) |
| POST | `/api/refresh` | drop the cluster read cache |
| GET | `/healthz` | unauthenticated liveness probe |

`POST` requests need the CSRF token; the page publishes it in the `_csrf` and
`_csrf_header` meta tags.

---

## Tech

Spring Boot 3.3, Spring Security (BCrypt, role-based access), Spring Data JPA,
Thymeleaf for the shell, plain JavaScript and hand-drawn SVG for the charts (no
CDN, so it works in an air-gapped cluster), H2 for local runs and MySQL for
Kubernetes. The Kubernetes client is built on the JDK HTTP client and the API
server's REST interface — no extra dependency, and it handles kubeconfig client
certificates, CA bundles and bearer tokens itself.

## Pipeline

`Jenkinsfile` runs: checkout → `mvn test` → `mvn package` → Docker build and tag
→ push to Docker Hub → apply the manifests → `kubectl set image` → wait for the
rollout, and `kubectl rollout undo` if it does not finish in time.

## Layout

```
src/main/java/com/devops/dashboard
├── k8s/          cluster connection, kubeconfig parsing, quantity parsing
├── service/      Kubernetes, Jenkins, Docker Hub, aggregation
├── controller/   dashboard view, JSON API, health
├── config/       security, demo data seeding
├── model/        JPA entities and view DTOs
└── repository/   Spring Data repositories
k8s/              manifests, including rbac.yaml
```
