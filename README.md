# DevOps Pipeline Dashboard

DevOps Pipeline Dashboard is a centralized cloud-native web application built with Spring Boot, Spring Security, Spring Data JPA, and Thymeleaf. It provides real-time visibility into CI/CD pipelines and Kubernetes deployments. 

Instead of constantly switching between Jenkins, Docker Hub, and Kubernetes dashboards, engineers can monitor build statuses, deployment states, Docker image versions, pod lifecycles, and cluster resource utilization from a single, glassmorphic dark-mode interface.

---

## Architecture Flow

```text
                GitHub
                   │
                   ▼
              Jenkins Pipeline
                   │
        ┌──────────┴──────────┐
        ▼                     ▼
   Build Status          Docker Build
                                │
                                ▼
                           Docker Hub
                                │
                                ▼
                         Kubernetes Cluster
                                │
      ┌──────────────┬──────────┴────────────┐
      ▼              ▼                       ▼
 Deployment      Pods/Services          Logs/Events
      │              │                       │
      └──────────────┴───────────────────────┘
                     │
                     ▼
         DevOps Pipeline Dashboard
```

---

## Features

1. **User Authentication**: Secure Login/Registration forms with password hashing (BCrypt) and role-based permissions (`Admin` vs `Developer`).
2. **Aggregated Stats (Overview)**: Real-time calculation of build success rates, counts of successful/failed/running builds, pod statuses, and registry image counts.
3. **Jenkins Build History**: Displays build runs, branch, triggers, timestamps, durations, and statuses (SUCCESS, FAILED, RUNNING).
4. **Docker Image Registry**: Displays published images, tag versions, sizes, and push history.
5. **Kubernetes Deployment Status**: Lists active cluster deployments, replica ratios, availability, and rolling update states.
6. **Live Pod Monitoring**: Inspects pod status, nodes, restart loop counts, namespaces, and CPU/Memory resource graphs.
7. **Terminal Console Logs**: Includes a monospaced terminal logs modal with text copy triggers to stream container console output.
8. **Alerts Center**: Highlights critical anomalies (CrashLoopBackOff, ImagePullBackOff, high CPU load). Admins can mark alerts resolved to dismiss them in real time.
9. **Timeline & Activity Log**: Chronological logs tracing deployment events.

---

## Tech Stack
- **Backend**: Java 17, Spring Boot 3.3.1, Spring Security 6, Spring Data JPA, Maven.
- **Database**: H2 (In-Memory default) / MySQL 8.x (Profile-activated).
- **Frontend**: HTML5, Thymeleaf, Custom Vanilla CSS (Dark theme / Glassmorphism), Vanilla JavaScript (AJAX Polling / WebSockets router).
- **DevOps**: Docker, Docker Compose, Jenkins (declarative Pipeline), Kubernetes (Deployments, Services, ConfigMaps, Secrets, Ingress).

---

## Running the Application

### Method 1: Local Spring Boot (Default Profile)
Builds and boots immediately with an in-memory H2 database:
```bash
# Compile and run (on port 8085)
mvn spring-boot:run
```
Open [http://localhost:8085](http://localhost:8085) in your web browser.

### Method 2: Docker Compose (Active MySQL Profile)
To build and run the application alongside a MySQL 8 container service:
```bash
docker-compose up --build -d
```
This sets up container networking, binds volume directory permissions, and launches the app on [http://localhost:8085](http://localhost:8085).

### Method 3: Kubernetes Manifest Orchestration
Standard deployment templates are located inside the `k8s/` folder. Apply them using:
```bash
kubectl apply -f k8s/
```
- **Access via NodePort**: `http://<node-ip>:30085`
- **Access via Ingress**: Map `dashboard.local` in your system hosts file to the Ingress Controller IP, and navigate to [http://dashboard.local](http://dashboard.local).

---

## CI/CD Jenkins Pipeline Configuration
The repository includes a declarative `Jenkinsfile` at the root. To run the pipeline:
1. Ensure Jenkins has tool definitions for **`Java 17`** and **`Maven 3.9`**.
2. Configure your credentials store with identifiers:
   - `docker-hub-credentials` (Username/Password for Docker Hub registry).
   - `k8s-kubeconfig` (Secret File containing your `.kube/config` settings).

---

## Default User Accounts
Log in on the portal using the following credentials:
- **Admin Role** (enables alert resolution): `admin@devops.com` / `admin123`
- **Developer Role**: `dev@devops.com` / `dev123`
