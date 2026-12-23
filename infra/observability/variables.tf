variable "grafana_url" {
  description = "Base URL of the existing Grafana Cloud stack."
  type        = string

  validation {
    condition     = can(regex("^https://[^/]+/?$", var.grafana_url))
    error_message = "grafana_url must be an HTTPS Grafana Cloud stack URL without a path."
  }
}

variable "prometheus_datasource_uid" {
  description = "UID of the existing Grafana Cloud Prometheus data source."
  type        = string
}

variable "cloudflare_account_id" {
  description = "Cloudflare account that owns the incident Worker."
  type        = string
}

variable "cloudflare_workers_dev_subdomain" {
  description = "Account's workers.dev subdomain, without the workers.dev suffix."
  type        = string

  validation {
    condition     = can(regex("^[a-z0-9-]+$", var.cloudflare_workers_dev_subdomain))
    error_message = "Use the account subdomain shown in Cloudflare Workers settings."
  }
}

variable "worker_name" {
  description = "Stable name of the monitoring ingress Worker."
  type        = string
  default     = "boardbuddy-incident-ingress"
}

variable "synthetic_probe_ids" {
  description = "One Grafana public probe ID to keep each HTTPS check within the Free allowance."
  type        = list(number)

  validation {
    condition     = length(var.synthetic_probe_ids) == 1 && var.synthetic_probe_ids[0] > 0
    error_message = "Choose exactly one enabled public probe ID from Grafana Cloud Synthetic Monitoring."
  }
}

variable "cpu_warning_percent" {
  description = "Sustained CPU utilization threshold."
  type        = number
  default     = 85

  validation {
    condition     = var.cpu_warning_percent > 0 && var.cpu_warning_percent <= 100
    error_message = "CPU threshold must be in (0, 100]."
  }
}

variable "memory_warning_percent" {
  description = "Sustained memory utilization threshold."
  type        = number
  default     = 85

  validation {
    condition     = var.memory_warning_percent > 0 && var.memory_warning_percent <= 100
    error_message = "Memory threshold must be in (0, 100]."
  }
}

variable "disk_warning_percent" {
  description = "Sustained root filesystem utilization threshold."
  type        = number
  default     = 85

  validation {
    condition     = var.disk_warning_percent > 0 && var.disk_warning_percent <= 100
    error_message = "Disk threshold must be in (0, 100]."
  }
}

variable "backend_p95_warning_seconds" {
  description = "Sustained backend HTTP p95 latency threshold."
  type        = number
  default     = 1.5

  validation {
    condition     = var.backend_p95_warning_seconds > 0
    error_message = "Backend latency threshold must be greater than zero seconds."
  }
}

variable "backend_5xx_warning_per_second" {
  description = "Sustained backend 5xx response rate threshold."
  type        = number
  default     = 0.01

  validation {
    condition     = var.backend_5xx_warning_per_second > 0
    error_message = "Backend error-rate threshold must be greater than zero."
  }
}

variable "backup_stale_after_seconds" {
  description = "Maximum age of the most recent successful production R2 backup."
  type        = number
  default     = 93600

  validation {
    condition     = var.backup_stale_after_seconds >= 86400
    error_message = "Backup staleness threshold must allow at least the daily schedule."
  }
}

variable "backup_metrics_enabled" {
  description = "Enable production backup alerts after the existing R2 backup service exports its success metrics."
  type        = bool
  default     = false
}

variable "worker_pipeline_enabled" {
  description = "Keep false until Cloudflare secrets and GitHub workflow settings are in place."
  type        = bool
  default     = false
}

variable "allow_staging_simulation" {
  description = "Temporarily enable the bounded staging-only signed simulation endpoint."
  type        = bool
  default     = false
}

variable "discord_monitoring_scope" {
  description = "Send signed Grafana notifications to the monitoring forum independently of investigations."
  type        = string
  default     = "off"

  validation {
    condition     = contains(["off", "staging", "all"], var.discord_monitoring_scope)
    error_message = "Choose off, staging, or all."
  }
}
