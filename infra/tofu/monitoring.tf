# Monitoring: Prometheus, Alertmanager and Grafana (kube-prometheus-stack), Loki for the logs,
# and Grafana Alloy, which ships the pod logs to Loki. Their settings are in deploy/monitoring.

resource "kubernetes_namespace_v1" "monitoring" {
  metadata {
    name = "monitoring"
  }
}

resource "random_password" "grafana" {
  length  = 24
  special = false
}

resource "helm_release" "monitoring" {
  name       = "monitoring"
  namespace  = kubernetes_namespace_v1.monitoring.metadata[0].name
  repository = "https://prometheus-community.github.io/helm-charts"
  chart      = "kube-prometheus-stack"
  version    = "94.2.2"
  timeout    = 1800 # the first start downloads many images; on a slow network this takes long

  values = [file("${path.module}/../../deploy/monitoring/kube-prometheus-stack.yaml")]

  set_sensitive = [{
    name  = "grafana.adminPassword"
    value = random_password.grafana.result
  }]
}

resource "helm_release" "loki" {
  name      = "loki"
  namespace = kubernetes_namespace_v1.monitoring.metadata[0].name
  chart     = "${path.module}/../../deploy/monitoring/loki"
  timeout   = 900
}

resource "helm_release" "alloy" {
  name       = "alloy"
  namespace  = kubernetes_namespace_v1.monitoring.metadata[0].name
  repository = "https://grafana.github.io/helm-charts"
  chart      = "alloy"
  version    = "1.12.1"
  timeout    = 900

  values     = [file("${path.module}/../../deploy/monitoring/alloy.yaml")]
  depends_on = [helm_release.loki]
}

# Grafana loads every ConfigMap labelled grafana_dashboard=1 as a dashboard.
resource "kubernetes_config_map_v1" "dashboard" {
  metadata {
    name      = "kiadasfigyelo-dashboard"
    namespace = kubernetes_namespace_v1.monitoring.metadata[0].name
    labels    = { grafana_dashboard = "1" }
  }

  data = {
    "kiadasfigyelo.json" = file("${path.module}/../../deploy/monitoring/dashboard.json")
  }
}

output "grafana_admin_password" {
  description = "Password of the Grafana admin user: tofu output -raw grafana_admin_password"
  value       = random_password.grafana.result
  sensitive   = true
}
