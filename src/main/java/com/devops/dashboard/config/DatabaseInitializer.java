package com.devops.dashboard.config;

import com.devops.dashboard.model.*;
import com.devops.dashboard.repository.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Arrays;

@Component
public class DatabaseInitializer implements CommandLineRunner {

    private final UserRepository userRepository;
    private final PipelineRepository pipelineRepository;
    private final DeploymentRepository deploymentRepository;
    private final PodRepository podRepository;
    private final DockerImageRepository dockerImageRepository;
    private final AlertRepository alertRepository;
    private final TimelineEventRepository timelineEventRepository;
    private final DeploymentLogRepository deploymentLogRepository;
    private final PasswordEncoder passwordEncoder;

    @Autowired
    public DatabaseInitializer(
            UserRepository userRepository,
            PipelineRepository pipelineRepository,
            DeploymentRepository deploymentRepository,
            PodRepository podRepository,
            DockerImageRepository dockerImageRepository,
            AlertRepository alertRepository,
            TimelineEventRepository timelineEventRepository,
            DeploymentLogRepository deploymentLogRepository,
            PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.pipelineRepository = pipelineRepository;
        this.deploymentRepository = deploymentRepository;
        this.podRepository = podRepository;
        this.dockerImageRepository = dockerImageRepository;
        this.alertRepository = alertRepository;
        this.timelineEventRepository = timelineEventRepository;
        this.deploymentLogRepository = deploymentLogRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    public void run(String... args) throws Exception {
        // Only run if database is empty
        if (userRepository.count() > 0) {
            return;
        }

        System.out.println("Seeding database with sample DevOps Pipeline Dashboard data...");

        // 1. Seed Users
        User admin = new User(null, "Admin Engineer", "admin@devops.com", passwordEncoder.encode("admin123"), "ROLE_ADMIN");
        User developer = new User(null, "Developer User", "dev@devops.com", passwordEncoder.encode("dev123"), "ROLE_DEVELOPER");
        userRepository.saveAll(Arrays.asList(admin, developer));

        // 2. Seed Pipelines (15 success, 2 failed, 1 running)
        LocalDateTime now = LocalDateTime.now();

        // 1 Running
        Pipeline pRunning = new Pipeline(null, "employee-service-pipeline", 103, "RUNNING", 45L, "main", "git_push", now.minusMinutes(2));
        pipelineRepository.save(pRunning);

        // 2 Failed
        Pipeline pFailed1 = new Pipeline(null, "payment-service-pipeline", 42, "FAILED", 112L, "feature/billing", "jane_dev", now.minusHours(2));
        Pipeline pFailed2 = new Pipeline(null, "employee-service-pipeline", 102, "FAILED", 85L, "feature/auth", "john_dev", now.minusHours(4));
        pipelineRepository.saveAll(Arrays.asList(pFailed1, pFailed2));

        // 15 Successful builds
        for (int i = 1; i <= 15; i++) {
            String branch = (i % 3 == 0) ? "develop" : "main";
            String trigger = (i % 2 == 0) ? "git_push" : "cron_trigger";
            long duration = 120L + (i * 10L);
            Pipeline pSuccess = new Pipeline(
                    null,
                    (i % 2 == 0) ? "employee-service-pipeline" : "auth-service-pipeline",
                    (i % 2 == 0) ? 80 + i : 50 + i,
                    "SUCCESS",
                    duration,
                    branch,
                    trigger,
                    now.minusDays(i)
            );
            pipelineRepository.save(pSuccess);
        }

        // 3. Seed Deployments
        Deployment dep1 = new Deployment(null, "employee-service", "production", 3, 3, 3, "RUNNING", "v2.0");
        Deployment dep2 = new Deployment(null, "auth-service", "production", 2, 2, 2, "RUNNING", "v1.2");
        Deployment dep3 = new Deployment(null, "inventory-service", "staging", 2, 1, 2, "ROLLING_UPDATE", "v1.5-beta");
        Deployment dep4 = new Deployment(null, "payment-service", "production", 2, 0, 0, "DEGRADED", "v1.0");
        deploymentRepository.saveAll(Arrays.asList(dep1, dep2, dep3, dep4));

        // 4. Seed Pods (linked to deployments by ID)
        // dep1: employee-service (ID 1)
        Pod pod1_1 = new Pod(null, "employee-service-5c689fd-x78qp", "production", "k8s-node-1", 0, "RUNNING", 12.5, 184.2, 1L);
        Pod pod1_2 = new Pod(null, "employee-service-5c689fd-w2zlm", "production", "k8s-node-2", 0, "RUNNING", 10.1, 190.0, 1L);
        Pod pod1_3 = new Pod(null, "employee-service-5c689fd-p9qts", "production", "k8s-node-1", 0, "RUNNING", 45.2, 178.5, 1L);

        // dep2: auth-service (ID 2)
        Pod pod2_1 = new Pod(null, "auth-service-7bb8c-a1b2c", "production", "k8s-node-3", 0, "RUNNING", 4.8, 128.0, 2L);
        Pod pod2_2 = new Pod(null, "auth-service-7bb8c-d4e5f", "production", "k8s-node-2", 1, "RUNNING", 5.2, 130.4, 2L);

        // dep3: inventory-service (ID 3)
        Pod pod3_1 = new Pod(null, "inventory-service-89f5c-mmzlm", "staging", "k8s-node-3", 0, "RUNNING", 8.5, 160.0, 3L);
        Pod pod3_2 = new Pod(null, "inventory-service-89f5c-ppqrs", "staging", "k8s-node-1", 0, "PENDING", 0.0, 0.0, 3L);

        // dep4: payment-service (ID 4)
        Pod pod4_1 = new Pod(null, "payment-service-bc99d-crash", "production", "k8s-node-3", 12, "CRASH_LOOP_BACK_OFF", 0.0, 0.0, 4L);
        Pod pod4_2 = new Pod(null, "payment-service-bc99d-pull", "production", "k8s-node-2", 0, "IMAGE_PULL_BACK_OFF", 0.0, 0.0, 4L);

        podRepository.saveAll(Arrays.asList(
                pod1_1, pod1_2, pod1_3,
                pod2_1, pod2_2,
                pod3_1, pod3_2,
                pod4_1, pod4_2
        ));

        // 5. Seed Docker Images
        DockerImage img1 = new DockerImage(null, "employee-service", "v2.0", "145MB", now.minusMinutes(10));
        DockerImage img2 = new DockerImage(null, "employee-service", "v1.1", "143MB", now.minusDays(1));
        DockerImage img3 = new DockerImage(null, "employee-service", "v1.0", "142MB", now.minusDays(5));

        DockerImage img4 = new DockerImage(null, "auth-service", "v1.2", "125MB", now.minusHours(8));
        DockerImage img5 = new DockerImage(null, "auth-service", "v1.1", "122MB", now.minusDays(3));
        DockerImage img6 = new DockerImage(null, "auth-service", "v1.0", "120MB", now.minusDays(10));

        DockerImage img7 = new DockerImage(null, "payment-service", "v1.0", "150MB", now.minusHours(4));
        DockerImage img8 = new DockerImage(null, "inventory-service", "v1.5-beta", "138MB", now.minusHours(1));

        dockerImageRepository.saveAll(Arrays.asList(
                img1, img2, img3,
                img4, img5, img6,
                img7, img8
        ));

        // 6. Seed Alerts
        Alert alert1 = new Alert(null, "Pod payment-service-bc99d-crash is in CrashLoopBackOff", "CRITICAL", now.minusMinutes(25), false);
        Alert alert2 = new Alert(null, "Pod payment-service-bc99d-pull failed to pull image (ImagePullBackOff)", "CRITICAL", now.minusMinutes(24), false);
        Alert alert3 = new Alert(null, "High CPU Usage (45.2%) on pod employee-service-5c689fd-p9qts", "WARNING", now.minusMinutes(10), false);
        Alert alert4 = new Alert(null, "Jenkins build #102 on branch feature/auth failed", "WARNING", now.minusHours(4), true);
        alertRepository.saveAll(Arrays.asList(alert1, alert2, alert3, alert4));

        // 7. Seed Timeline Events
        TimelineEvent t1 = new TimelineEvent(null, now.minusMinutes(10), "12:35 PM", "Rolling Update Completed: 3/3 pods running for employee-service:v2.0");
        TimelineEvent t2 = new TimelineEvent(null, now.minusMinutes(11), "12:34 PM", "Kubernetes Deployment Started: rolling out employee-service:v2.0");
        TimelineEvent t3 = new TimelineEvent(null, now.minusMinutes(12), "12:33 PM", "Docker Image Pushed: employee-service:v2.0 (145MB) to Docker Hub");
        TimelineEvent t4 = new TimelineEvent(null, now.minusMinutes(14), "12:31 PM", "Docker Image Built: employee-service:v2.0 locally completed");
        TimelineEvent t5 = new TimelineEvent(null, now.minusMinutes(17), "12:28 PM", "Jenkins Build Successful: #103 on main branch completed in 3m 10s");
        TimelineEvent t6 = new TimelineEvent(null, now.minusMinutes(20), "12:25 PM", "Jenkins Build Started: #103 triggered on branch main by git_push");
        timelineEventRepository.saveAll(Arrays.asList(t1, t2, t3, t4, t5, t6));

        // 8. Seed Deployment Logs
        String logEmp = """
                [2026-07-06 12:34:10] INFO  com.devops.employee.Application - Starting Application v2.0 on employee-service-5c689fd-x78qp...
                [2026-07-06 12:34:11] INFO  org.springframework.context.support.PostProcessorRegistrationDelegate$BeanPostProcessorChecker - Bean 'org.springframework.transaction.config.internalTransactionAspect' of type [org.springframework.transaction.aspect.AnnotationTransactionAspect] is not eligible for getting processed by all BeanPostProcessors
                [2026-07-06 12:34:12] INFO  org.hibernate.Version - HHH000412: Hibernate ORM core version 6.5.2.Final
                [2026-07-06 12:34:13] INFO  org.hibernate.cfg.Environment - HHH000206: database connection settings: driver=com.mysql.cj.jdbc.Driver, url=jdbc:mysql://mysql-prod:3306/db
                [2026-07-06 12:34:15] INFO  com.zaxxer.hikari.HikariDataSource - HikariPool-1 - Starting...
                [2026-07-06 12:34:16] INFO  com.zaxxer.hikari.pool.HikariPool - HikariPool-1 - Added connection com.mysql.cj.jdbc.ConnectionImpl@6483bd2
                [2026-07-06 12:34:16] INFO  com.zaxxer.hikari.HikariDataSource - HikariPool-1 - Start completed.
                [2026-07-06 12:34:18] INFO  org.hibernate.engine.transaction.jta.platform.internal.JtaPlatformInitiator - HHH000490: Using JtaPlatform implementation: [org.hibernate.engine.transaction.jta.platform.internal.NoJtaPlatform]
                [2026-07-06 12:34:20] INFO  org.springframework.boot.web.embedded.tomcat.TomcatWebServer - Tomcat initialized with port(s): 8080 (http)
                [2026-07-06 12:34:21] INFO  org.apache.coyote.http11.Http11NioProtocol - Initializing Coyote HTTP/11 on http-nio-8080
                [2026-07-06 12:34:21] INFO  org.apache.coyote.http11.Http11NioProtocol - Starting ProtocolHandler ["http-nio-8080"]
                [2026-07-06 12:34:22] INFO  org.springframework.boot.web.embedded.tomcat.TomcatWebServer - Tomcat started on port(s): 8080 (http) with context path '/'
                [2026-07-06 12:34:23] INFO  com.devops.employee.Application - Started Application in 13.245 seconds (process running for 14.1)
                [2026-07-06 12:34:25] INFO  com.devops.employee.controller.EmployeeController - Initializing Employee Service REST API Endpoints...
                """;

        String logAuth = """
                [2026-07-06 04:30:15] INFO  com.devops.auth.Application - Starting Application v1.2 on auth-service-7bb8c-a1b2c...
                [2026-07-06 04:30:17] INFO  org.hibernate.Version - HHH000412: Hibernate ORM core version 6.5.2.Final
                [2026-07-06 04:30:18] INFO  com.zaxxer.hikari.HikariDataSource - HikariPool-1 - Start completed.
                [2026-07-06 04:30:22] INFO  org.springframework.boot.web.embedded.tomcat.TomcatWebServer - Tomcat started on port(s): 8081 (http) with context path '/auth'
                [2026-07-06 04:30:23] INFO  com.devops.auth.Application - Started Application in 8.125 seconds
                [2026-07-06 04:30:25] INFO  com.devops.auth.security.JWTTokenProvider - Initialized JWT Token Key generation. RSA 2048 keys active.
                """;

        String logInv = """
                [2026-07-06 11:30:00] INFO  com.devops.inventory.Application - Starting Application v1.5-beta on inventory-service-89f5c-mmzlm...
                [2026-07-06 11:30:02] INFO  com.zaxxer.hikari.HikariDataSource - HikariPool-1 - Start completed.
                [2026-07-06 11:30:06] INFO  org.springframework.boot.web.embedded.tomcat.TomcatWebServer - Tomcat started on port(s): 8082 (http)
                [2026-07-06 11:30:07] INFO  com.devops.inventory.Application - Started Application in 7.420 seconds
                [2026-07-06 11:30:10] WARN  com.devops.inventory.service.StockService - Connection timeout reading supplier inventory API, retrying...
                [2026-07-06 11:31:12] INFO  com.devops.inventory.service.StockService - Successfully synced inventory from fallback backup server.
                [2026-07-06 11:32:00] INFO  com.devops.inventory.controller.Deployment - Initiating Rolling Update deployment rollout...
                [2026-07-06 11:32:15] INFO  com.devops.inventory.controller.Deployment - Terminating old replica pods...
                """;

        String logPay = """
                [2026-07-06 08:20:10] INFO  com.devops.payment.Application - Starting Application v1.0 on payment-service-bc99d-crash...
                [2026-07-06 08:20:11] ERROR org.springframework.boot.SpringApplication - Application run failed
                java.lang.NullPointerException: Cannot invoke "com.devops.payment.config.GatewayConfig.getApiKey()" because "this.config" is null
                \tat com.devops.payment.service.StripeService.init(StripeService.java:34)
                \tat java.base/jdk.internal.reflect.DirectMethodHandleAccessor.invoke(DirectMethodHandleAccessor.java:103)
                \tat java.base/java.lang.reflect.Method.invoke(Method.java:580)
                \tat org.springframework.beans.factory.annotation.InitDestroyAnnotationBeanPostProcessor$LifecycleMethod.invoke(InitDestroyAnnotationBeanPostProcessor.java:457)
                \tat org.springframework.beans.factory.annotation.InitDestroyAnnotationBeanPostProcessor$LifecycleMetadata.invokeInitMethods(InitDestroyAnnotationBeanPostProcessor.java:401)
                \tat org.springframework.beans.factory.annotation.InitDestroyAnnotationBeanPostProcessor.postProcessBeforeInitialization(InitDestroyAnnotationBeanPostProcessor.java:169)
                \tat org.springframework.beans.factory.support.AbstractAutowireCapableBeanFactory.applyBeanPostProcessorsBeforeInitialization(AbstractAutowireCapableBeanFactory.java:422)
                \tat org.springframework.beans.factory.support.AbstractAutowireCapableBeanFactory.initializeBean(AbstractAutowireCapableBeanFactory.java:1798)
                \tat org.springframework.beans.factory.support.AbstractAutowireCapableBeanFactory.doCreateBean(AbstractAutowireCapableBeanFactory.java:600)
                [2026-07-06 08:21:00] INFO  com.devops.payment.Application - Restarting Application pod. Restart Count: 1
                ...
                [2026-07-06 08:28:40] INFO  com.devops.payment.Application - Restarting Application pod. Restart Count: 12
                [2026-07-06 08:28:41] ERROR org.springframework.boot.SpringApplication - Application run failed
                java.lang.NullPointerException: Cannot invoke "com.devops.payment.config.GatewayConfig.getApiKey()" because "this.config" is null
                [2026-07-06 08:28:42] WARN  k8s.pod.lifecycle - Pod payment-service-bc99d-crash back-off restarting failed container
                """;

        deploymentLogRepository.save(new DeploymentLog(null, 1L, now.minusMinutes(10), logEmp));
        deploymentLogRepository.save(new DeploymentLog(null, 2L, now.minusHours(8), logAuth));
        deploymentLogRepository.save(new DeploymentLog(null, 3L, now.minusHours(1), logInv));
        deploymentLogRepository.save(new DeploymentLog(null, 4L, now.minusHours(4), logPay));

        System.out.println("DevOps Database Seeding Complete!");
    }
}
