pipeline {
    agent any

    environment {
        // Reads from Jenkins job properties, falling back to your default repository
        DOCKER_HUB_REPO = "${env.DOCKER_HUB_REPO ?: 'Sanjay-Hegde16/devops-pipeline-dashboard'}"
        DOCKER_REGISTRY_CREDENTIALS_ID = "${env.DOCKER_REGISTRY_CREDENTIALS_ID ?: 'docker-hub-credentials'}"
        KUBECONFIG_CREDENTIALS_ID = "${env.KUBECONFIG_CREDENTIALS_ID ?: 'k8s-kubeconfig'}"
        APP_PORT = '8085'
    }

    tools {
        maven 'Maven 3.9'
        jdk 'Java 17'
    }

    stages {
        stage('Checkout') {
            steps {
                checkout scm
            }
        }

        stage('Build & Test') {
            steps {
                sh 'mvn clean test'
            }
        }

        stage('Package') {
            steps {
                sh 'mvn package -DskipTests'
            }
        }

        stage('Docker Build & Tag') {
            steps {
                script {
                    sh "docker build -t ${DOCKER_HUB_REPO}:${BUILD_NUMBER} ."
                    sh "docker build -t ${DOCKER_HUB_REPO}:latest ."
                }
            }
        }

        stage('Docker Push') {
            steps {
                script {
                    withCredentials([usernamePassword(credentialsId: DOCKER_REGISTRY_CREDENTIALS_ID, usernameVariable: 'DOCKER_USER', passwordVariable: 'DOCKER_PASS')]) {
                        sh "echo ${DOCKER_PASS} | docker login -u ${DOCKER_USER} --password-stdin"
                        sh "docker push ${DOCKER_HUB_REPO}:${BUILD_NUMBER}"
                        sh "docker push ${DOCKER_HUB_REPO}:latest"
                    }
                }
            }
        }

        stage('Deploy to Kubernetes') {
            steps {
                script {
                    withCredentials([file(credentialsId: KUBECONFIG_CREDENTIALS_ID, variable: 'KUBECONFIG')]) {
                        // Create namespace, configs, secrets
                        sh 'kubectl apply -f k8s/namespace.yaml --kubeconfig=${KUBECONFIG}'
                        // ServiceAccount + Role so the pod may read the cluster it runs in
                        sh 'kubectl apply -f k8s/rbac.yaml --kubeconfig=${KUBECONFIG}'
                        sh 'kubectl apply -f k8s/secret.yaml --kubeconfig=${KUBECONFIG}'
                        sh 'kubectl apply -f k8s/configmap.yaml --kubeconfig=${KUBECONFIG}'
                        sh 'kubectl apply -f k8s/persistent-volume.yaml --kubeconfig=${KUBECONFIG}'
                        sh 'kubectl apply -f k8s/persistent-volume-claim.yaml --kubeconfig=${KUBECONFIG}'
                        sh 'kubectl apply -f k8s/mysql-deployment.yaml --kubeconfig=${KUBECONFIG}'
                        sh 'kubectl apply -f k8s/mysql-service.yaml --kubeconfig=${KUBECONFIG}'
                        
                        // Apply the manifests as they are in git, then move the
                        // image forward with kubectl so the file stays unmodified.
                        sh 'kubectl apply -f k8s/dashboard-deployment.yaml --kubeconfig=${KUBECONFIG}'
                        sh 'kubectl apply -f k8s/dashboard-service.yaml --kubeconfig=${KUBECONFIG}'
                        sh 'kubectl apply -f k8s/ingress.yaml --kubeconfig=${KUBECONFIG}'
                        sh "kubectl set image deployment/dashboard-app dashboard=${DOCKER_HUB_REPO}:${BUILD_NUMBER} -n devops --kubeconfig=\${KUBECONFIG}"

                        // Wait for the rollout and roll back if it does not finish
                        sh '''
                            if ! kubectl rollout status deployment/dashboard-app -n devops --timeout=180s --kubeconfig=${KUBECONFIG}; then
                                echo "Rollout failed, undoing"
                                kubectl rollout undo deployment/dashboard-app -n devops --kubeconfig=${KUBECONFIG}
                                exit 1
                            fi
                        '''
                    }
                }
            }
        }
    }

    post {
        success {
            echo "CI/CD Pipeline execution completed successfully! Dashboard has been deployed to Kubernetes."
        }
        failure {
            echo "CI/CD Pipeline failed. Inspect build console output for troubleshooting."
        }
    }
}
