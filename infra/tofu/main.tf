# The local Kubernetes environment: a kind cluster with a staging and a prod namespace,
# a generated database password for each, Argo CD and the two Argo CD applications.
#
#   tofu init && tofu apply    create or update
#   tofu destroy               remove everything

locals {
  environments = toset(["staging", "prod"])
}

resource "kind_cluster" "this" {
  name           = "kiadasfigyelo"
  node_image     = "kindest/node:v1.34.11@sha256:44e222ee2132dab25ff87301682f89eb82c7880ea3a1bf543bfe9708fd08d67d"
  wait_for_ready = true

  kind_config {
    kind        = "Cluster"
    api_version = "kind.x-k8s.io/v1alpha4"

    networking {
      api_server_address = "127.0.0.1"
    }

    node {
      role = "control-plane"

      # NodePorts published on localhost: staging 8081, prod 8082, Argo CD 8090,
      # Grafana 3000 and Prometheus 9090 (monitoring).
      extra_port_mappings {
        container_port = 30081
        host_port      = 8081
        listen_address = "127.0.0.1"
      }
      extra_port_mappings {
        container_port = 30082
        host_port      = 8082
        listen_address = "127.0.0.1"
      }
      extra_port_mappings {
        container_port = 30090
        host_port      = 8090
        listen_address = "127.0.0.1"
      }
      extra_port_mappings {
        container_port = 30300
        host_port      = 3000
        listen_address = "127.0.0.1"
      }
      extra_port_mappings {
        container_port = 30909
        host_port      = 9090
        listen_address = "127.0.0.1"
      }
    }
  }
}

resource "kubernetes_namespace_v1" "env" {
  for_each = local.environments

  metadata {
    name = each.key
  }
}

# The database passwords are generated here. They only exist in the cluster (Secret) and in
# the local, git-ignored state file, never in Git.
resource "random_password" "db" {
  for_each = local.environments

  length  = 32
  special = false
}

resource "kubernetes_secret_v1" "db" {
  for_each = local.environments

  metadata {
    name      = "db-credentials"
    namespace = kubernetes_namespace_v1.env[each.key].metadata[0].name
  }

  data = {
    password = random_password.db[each.key].result
  }
}

resource "helm_release" "argocd" {
  name             = "argocd"
  namespace        = "argocd"
  create_namespace = true
  repository       = "https://argoproj.github.io/argo-helm"
  chart            = "argo-cd"
  version          = "10.10.0" # Argo CD v3.5.4
  timeout          = 600

  values = [yamlencode({
    dex           = { enabled = false } # no single sign-on, only the built-in admin user
    notifications = { enabled = false }
    configs = {
      params = { "server.insecure" = true }         # plain HTTP, only on localhost
      cm     = { "timeout.reconciliation" = "60s" } # look at Git every minute
    }
    server = {
      service = { type = "NodePort", nodePortHttp = 30090 }
    }
  })]
}

# The Argo CD applications are plain manifests in Git (deploy/argocd/templates). OpenTofu
# installs them once as a small Helm release; from then on Argo CD keeps the namespaces
# equal to Git.
resource "helm_release" "argocd_apps" {
  name      = "argocd-apps"
  namespace = "argocd"
  chart     = "${path.module}/../../deploy/argocd"

  depends_on = [helm_release.argocd, kubernetes_secret_v1.db]
}

output "urls" {
  value = {
    staging    = "http://localhost:8081"
    prod       = "http://localhost:8082"
    argocd     = "http://localhost:8090"
    grafana    = "http://localhost:3000"
    prometheus = "http://localhost:9090"
  }
}
