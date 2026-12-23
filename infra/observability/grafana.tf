locals {
  targets = {
    staging = {
      host       = "boardbuddy-stg"
      health_url = "https://api-stg.boardbuddy.kr/actuator/health"
    }
    production = {
      host       = "boardbuddy-prod"
      health_url = "https://api.boardbuddy.kr/actuator/health"
    }
  }

  base_rules = flatten([
    for environment, target in local.targets : [
      {
        name     = "BoardBuddyCpuPressure"
        env      = environment
        host     = target.host
        service  = "host"
        severity = "warning"
        duration = "10m"
        query    = "100 - (avg by (environment, host) (rate(node_cpu_seconds_total{mode=\"idle\",environment=\"${environment}\",host=\"${target.host}\"}[5m])) * 100) > ${var.cpu_warning_percent}"
        summary  = "Sustained host CPU pressure on ${target.host}."
      },
      {
        name     = "BoardBuddyMemoryPressure"
        env      = environment
        host     = target.host
        service  = "host"
        severity = "warning"
        duration = "10m"
        query    = "(1 - node_memory_MemAvailable_bytes{environment=\"${environment}\",host=\"${target.host}\"} / node_memory_MemTotal_bytes{environment=\"${environment}\",host=\"${target.host}\"}) * 100 > ${var.memory_warning_percent}"
        summary  = "Sustained host memory pressure on ${target.host}."
      },
      {
        name     = "BoardBuddyDiskPressure"
        env      = environment
        host     = target.host
        service  = "host"
        severity = "critical"
        duration = "10m"
        query    = "100 * (1 - node_filesystem_avail_bytes{mountpoint=\"/\",fstype!~\"tmpfs|overlay\",environment=\"${environment}\",host=\"${target.host}\"} / node_filesystem_size_bytes{mountpoint=\"/\",fstype!~\"tmpfs|overlay\",environment=\"${environment}\",host=\"${target.host}\"}) > ${var.disk_warning_percent}"
        summary  = "Root filesystem is running low on ${target.host}."
      },
      {
        name     = "BoardBuddyContainerMissing"
        env      = environment
        host     = target.host
        service  = "boardbuddy-backend"
        severity = "critical"
        duration = "2m"
        query    = "1 - boardbuddy_container_present{container=\"boardbuddy-backend\",environment=\"${environment}\"} > 0 or absent_over_time(boardbuddy_container_present{container=\"boardbuddy-backend\",environment=\"${environment}\"}[5m])"
        summary  = "Expected backend container telemetry is missing on ${target.host}."
      },
      {
        name     = "BoardBuddyContainerNotRunning"
        env      = environment
        host     = target.host
        service  = "boardbuddy-backend"
        severity = "critical"
        duration = "2m"
        query    = "1 - boardbuddy_container_running{container=\"boardbuddy-backend\",environment=\"${environment}\"} > 0"
        summary  = "Backend container is not running on ${target.host}."
      },
      {
        name     = "BoardBuddyContainerUnhealthy"
        env      = environment
        host     = target.host
        service  = "boardbuddy-backend"
        severity = "critical"
        duration = "2m"
        query    = "1 - boardbuddy_container_healthy{container=\"boardbuddy-backend\",environment=\"${environment}\"} > 0"
        summary  = "Backend container health check is failing on ${target.host}."
      },
      {
        name     = "BoardBuddyContainerMetricsStale"
        env      = environment
        host     = target.host
        service  = "host"
        severity = "critical"
        duration = "2m"
        query    = "time() - boardbuddy_container_metrics_last_run_timestamp_seconds{environment=\"${environment}\",host=\"${target.host}\"} > 180 or absent_over_time(boardbuddy_container_metrics_last_run_timestamp_seconds{environment=\"${environment}\",host=\"${target.host}\"}[5m])"
        summary  = "Container state metrics are stale on ${target.host}."
      },
      {
        name     = "BoardBuddyDatabaseMissing"
        env      = environment
        host     = target.host
        service  = "database"
        severity = "critical"
        duration = "2m"
        query    = "1 - boardbuddy_container_present{container=\"boardbuddy-mysql\",environment=\"${environment}\"} > 0 or absent_over_time(boardbuddy_container_present{container=\"boardbuddy-mysql\",environment=\"${environment}\"}[5m])"
        summary  = "Expected MySQL container telemetry is missing on ${target.host}."
      },
      {
        name     = "BoardBuddyDatabaseNotRunning"
        env      = environment
        host     = target.host
        service  = "database"
        severity = "critical"
        duration = "2m"
        query    = "1 - boardbuddy_container_running{container=\"boardbuddy-mysql\",environment=\"${environment}\"} > 0"
        summary  = "MySQL container is not running on ${target.host}."
      },
      {
        name     = "BoardBuddyDatabaseUnhealthy"
        env      = environment
        host     = target.host
        service  = "database"
        severity = "critical"
        duration = "2m"
        query    = "1 - boardbuddy_container_healthy{container=\"boardbuddy-mysql\",environment=\"${environment}\"} > 0"
        summary  = "MySQL container health check is failing on ${target.host}."
      },
      {
        name     = "BoardBuddyDatabaseRestarted"
        env      = environment
        host     = target.host
        service  = "database"
        severity = "warning"
        duration = "0s"
        query    = "changes(boardbuddy_container_restart_count{container=\"boardbuddy-mysql\",environment=\"${environment}\"}[5m]) > 0"
        summary  = "MySQL container restarted on ${target.host}."
      },
      {
        name     = "BoardBuddyBackendRestarted"
        env      = environment
        host     = target.host
        service  = "boardbuddy-backend"
        severity = "warning"
        duration = "0s"
        query    = "changes(boardbuddy_container_restart_count{container=\"boardbuddy-backend\",environment=\"${environment}\"}[5m]) > 0"
        summary  = "Backend container restarted on ${target.host}."
      },
      {
        name     = "BoardBuddyBackendUnreachable"
        env      = environment
        host     = target.host
        service  = "boardbuddy-backend"
        severity = "critical"
        duration = "2m"
        query    = "1 - up{job=\"boardbuddy-backend\",environment=\"${environment}\",host=\"${target.host}\"} > 0 or absent_over_time(up{job=\"boardbuddy-backend\",environment=\"${environment}\",host=\"${target.host}\"}[5m])"
        summary  = "Protected backend metrics scrape failed on ${target.host}."
      },
      {
        name     = "BoardBuddyBackendServerErrors"
        env      = environment
        host     = target.host
        service  = "boardbuddy-backend"
        severity = "warning"
        duration = "5m"
        query    = "sum(rate(http_server_requests_seconds_count{status=~\"5..\",environment=\"${environment}\",host=\"${target.host}\"}[5m])) > ${var.backend_5xx_warning_per_second}"
        summary  = "Backend 5xx responses are above the configured rate on ${target.host}."
      },
      {
        name     = "BoardBuddyBackendLatency"
        env      = environment
        host     = target.host
        service  = "boardbuddy-backend"
        severity = "warning"
        duration = "10m"
        query    = "histogram_quantile(0.95, sum by (le, environment, host) (rate(http_server_requests_seconds_bucket{environment=\"${environment}\",host=\"${target.host}\"}[5m]))) > ${var.backend_p95_warning_seconds}"
        summary  = "Backend p95 latency is above the configured limit on ${target.host}."
      },
      {
        name     = "BoardBuddyPublicHealthFailed"
        env      = environment
        host     = target.host
        service  = "synthetic"
        severity = "critical"
        duration = "2m"
        query    = "1 - min_over_time(probe_success{job=\"boardbuddy-${environment}-health\"}[5m]) > 0 or absent_over_time(probe_success{job=\"boardbuddy-${environment}-health\"}[12m])"
        summary  = "Grafana's public HTTP check failed for ${target.health_url}."
      },
      {
        name     = "BoardBuddyTelemetryMissing"
        env      = environment
        host     = target.host
        service  = "alloy"
        severity = "critical"
        duration = "3m"
        query    = "(1 - up{job=\"boardbuddy-node\",environment=\"${environment}\",host=\"${target.host}\"} > 0) or absent_over_time(up{job=\"boardbuddy-node\",environment=\"${environment}\",host=\"${target.host}\"}[5m])"
        summary  = "Host telemetry has stopped arriving from ${target.host}."
      },
      {
        name        = "BoardBuddyTlsCertificateExpiring"
        env         = environment
        host        = target.host
        service     = "synthetic"
        severity    = "warning"
        duration    = "0s"
        investigate = false
        query       = "probe_ssl_earliest_cert_expiry{job=\"boardbuddy-${environment}-health\"} - time() < 1209600"
        summary     = "TLS certificate is within fourteen days of expiry for ${target.health_url}."
      },
    ]
  ])

  backup_rules = var.backup_metrics_enabled ? [
    {
      name     = "BoardBuddyBackupFailed"
      env      = "production"
      host     = local.targets.production.host
      service  = "backup"
      severity = "critical"
      duration = "0s"
      query    = "1 - boardbuddy_backup_last_run_success{environment=\"production\",host=\"${local.targets.production.host}\"} > 0"
      summary  = "The most recent production R2 backup failed."
    },
    {
      name     = "BoardBuddyBackupStale"
      env      = "production"
      host     = local.targets.production.host
      service  = "backup"
      severity = "critical"
      duration = "5m"
      query    = "time() - boardbuddy_backup_last_success_timestamp_seconds{environment=\"production\",host=\"${local.targets.production.host}\"} > ${var.backup_stale_after_seconds}"
      summary  = "No successful production R2 backup has completed within the configured window."
    },
    {
      name     = "BoardBuddyBackupMetricsMissing"
      env      = "production"
      host     = local.targets.production.host
      service  = "backup"
      severity = "critical"
      duration = "5m"
      query    = "absent_over_time(boardbuddy_backup_last_success_timestamp_seconds{environment=\"production\",host=\"${local.targets.production.host}\"}[26h])"
      summary  = "Production R2 backup freshness metrics are missing."
    },
  ] : []

  alert_rules = { for rule in concat(local.base_rules, local.backup_rules) : "${rule.env}-${rule.name}" => rule }
}

resource "grafana_folder" "observability" {
  org_id = 1
  title  = "BoardBuddy Observability"
  uid    = "boardbuddy-observability"
}

resource "grafana_synthetic_monitoring_check" "public_health" {
  for_each = local.targets

  job       = "boardbuddy-${each.key}-health"
  target    = each.value.health_url
  enabled   = true
  frequency = 300000
  timeout   = 10000
  probes    = var.synthetic_probe_ids
  labels = {
    environment = each.key
    host        = each.value.host
    service     = "synthetic"
  }

  settings {
    http {
      method                          = "GET"
      valid_status_codes              = [200]
      fail_if_body_not_matches_regexp = ["\\\"status\\\"\\s*:\\s*\\\"UP\\\""]
    }
  }
}

resource "grafana_contact_point" "incident_worker" {
  org_id             = 1
  name               = "BoardBuddy incident ingress"
  disable_provenance = true # Its HMAC secret is configured outside Terraform state.

  webhook {
    url         = "${local.worker_url}/v1/grafana"
    http_method = "POST"
    max_alerts  = 10
  }

  # Set the HMAC secret in the Grafana UI after apply. Keeping the entire
  # webhook and Discord blocks out of change planning preserves UI-managed secrets.
  lifecycle {
    ignore_changes = [webhook, discord]
  }
}

resource "grafana_rule_group" "boardbuddy" {
  org_id           = 1
  name             = "BoardBuddy infrastructure"
  folder_uid       = grafana_folder.observability.uid
  interval_seconds = 60

  dynamic "rule" {
    for_each = local.alert_rules
    content {
      name      = rule.value.name
      condition = "A"
      for       = rule.value.duration
      # Threshold filters intentionally return no series when healthy.
      # Missing probes, scrapes and collector output have explicit absence windows.
      no_data_state  = "OK"
      exec_err_state = "Error"
      labels = {
        application = "boardbuddy-backend"
        environment = rule.value.env
        host        = rule.value.host
        service     = rule.value.service
        severity    = rule.value.severity
      }
      annotations = {
        summary = rule.value.summary
      }

      data {
        ref_id         = "A"
        datasource_uid = var.prometheus_datasource_uid
        relative_time_range {
          from = 600
          to   = 0
        }
        model = jsonencode({
          datasource = {
            type = "prometheus"
            uid  = var.prometheus_datasource_uid
          }
          editorMode    = "code"
          expr          = rule.value.query
          instant       = true
          intervalMs    = 1000
          maxDataPoints = 43200
          refId         = "A"
        })
      }

      notification_settings {
        contact_point   = grafana_contact_point.incident_worker.name
        group_by        = ["alertname", "environment", "host"]
        group_wait      = "30s"
        group_interval  = "5m"
        repeat_interval = "4h"
      }
    }
  }
}

resource "grafana_dashboard" "boardbuddy_overview" {
  org_id      = 1
  folder      = grafana_folder.observability.uid
  config_json = replace(file("${path.module}/../../ops/monitoring/grafana/dashboards/boardbuddy-overview.json"), "__PROMETHEUS_UID__", var.prometheus_datasource_uid)
  overwrite   = true
}

output "synthetic_probe_names" {
  description = "Public probe names and IDs; select one ID in synthetic_probe_ids."
  value       = data.grafana_synthetic_monitoring_probes.public.probes
}
