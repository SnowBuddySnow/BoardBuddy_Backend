locals {
  worker_build_root = "${path.module}/../../ops/incidents/worker/build"
  worker_url        = "https://${var.worker_name}.${var.cloudflare_workers_dev_subdomain}.workers.dev"

  worker_files = {
    "src/discord.js" = {
      content_file = "${local.worker_build_root}/src/discord.js"
      content_type = "application/javascript+module"
    }
    "src/state.js" = {
      content_file = "${local.worker_build_root}/src/state.js"
      content_type = "application/javascript+module"
    }
    "src/security.js" = {
      content_file = "${local.worker_build_root}/src/security.js"
      content_type = "application/javascript+module"
    }
    "src/payload.js" = {
      content_file = "${local.worker_build_root}/src/payload.js"
      content_type = "application/javascript+module"
    }
    "config.js" = {
      content_file = "${local.worker_build_root}/config.js"
      content_type = "application/javascript+module"
    }
  }
}

resource "cloudflare_workers_script" "incident_ingress" {
  account_id         = var.cloudflare_account_id
  script_name        = var.worker_name
  main_module        = "src/index.js"
  content_file       = "${local.worker_build_root}/src/index.js"
  content_sha256     = filesha256("${local.worker_build_root}/src/index.js")
  compatibility_date = "2026-10-30"
  keep_bindings      = ["secret_text"]
  logpush            = false

  files = local.worker_files

  migrations = {
    new_tag            = "v1"
    new_sqlite_classes = ["IncidentState"]
  }

  bindings = [
    {
      name       = "INCIDENTS"
      type       = "durable_object_namespace"
      class_name = "IncidentState"
    },
    {
      name = "DISCORD_MONITORING_SCOPE"
      type = "plain_text"
      text = var.discord_monitoring_scope
    },
    {
      name = "PIPELINE_ENABLED"
      type = "plain_text"
      text = tostring(var.worker_pipeline_enabled)
    },
    {
      name = "ALLOW_STAGING_SIMULATION"
      type = "plain_text"
      text = tostring(var.allow_staging_simulation)
    },
    {
      name = "GITHUB_OWNER"
      type = "plain_text"
      text = "SnowBuddySnow"
    },
    {
      name = "GITHUB_REPOSITORY"
      type = "plain_text"
      text = "BoardBuddy_Backend"
    },
    {
      name = "GITHUB_WORKFLOW"
      type = "plain_text"
      text = "incident-investigation.yml"
    },
    {
      name = "GITHUB_REF_STAGING"
      type = "plain_text"
      text = "develop"
    },
    {
      name = "GITHUB_REF_PRODUCTION"
      type = "plain_text"
      text = "main"
    },
    {
      name = "GITHUB_API_VERSION"
      type = "plain_text"
      text = "2026-03-10"
    },
  ]

  observability = {
    enabled            = true
    head_sampling_rate = 0.1
    logs = {
      enabled            = true
      invocation_logs    = true
      head_sampling_rate = 0.1
      persist            = true
    }
    traces = {
      enabled            = false
      head_sampling_rate = 0.1
      persist            = true
    }
  }

  lifecycle {
    prevent_destroy = true

    precondition {
      condition     = filesha256("${local.worker_build_root}/src/index.js") != sha256("")
      error_message = "Build the Worker before planning: its entry module must not be empty."
    }
  }
}

resource "cloudflare_workers_script_subdomain" "incident_ingress" {
  account_id       = var.cloudflare_account_id
  script_name      = cloudflare_workers_script.incident_ingress.script_name
  enabled          = true
  previews_enabled = false
}

output "incident_worker_url" {
  description = "HTTPS endpoint for Grafana and GitHub repository variable INCIDENT_WORKER_URL."
  value       = local.worker_url
}
