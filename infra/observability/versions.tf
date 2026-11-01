terraform {
  required_version = ">= 1.12.0, < 2.0.0"

  required_providers {
    cloudflare = {
      source  = "cloudflare/cloudflare"
      version = "= 5.28.1"
    }
    grafana = {
      source  = "grafana/grafana"
      version = "= 4.47.0"
    }
  }

  backend "s3" {}
}

provider "cloudflare" {}

provider "grafana" {
  url    = var.grafana_url
  org_id = 1 # Grafana Cloud's internal stack organization, verified via /api/user.
}

data "grafana_synthetic_monitoring_probes" "public" {}
