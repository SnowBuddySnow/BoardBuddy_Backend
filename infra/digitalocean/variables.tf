variable "environment" {
  description = "Deployment environment represented by this state."
  type        = string

  validation {
    condition     = contains(["staging", "production"], var.environment)
    error_message = "environment must be staging or production."
  }
}

variable "existing_droplet_id" {
  description = "Numeric ID of the existing Droplet. Used by the explicit import command only."
  type        = string

  validation {
    condition     = can(regex("^[1-9][0-9]+$", var.existing_droplet_id))
    error_message = "existing_droplet_id must be a positive numeric DigitalOcean Droplet ID."
  }
}

variable "droplet_name" {
  description = "Existing Droplet name."
  type        = string

  validation {
    condition     = can(regex("^[a-z0-9](?:[a-z0-9.-]{0,61}[a-z0-9])?$", var.droplet_name))
    error_message = "droplet_name must be a valid lowercase hostname."
  }
}

variable "region" {
  description = "DigitalOcean region slug containing the existing Droplet."
  type        = string
}

variable "droplet_size" {
  description = "DigitalOcean size slug matching the existing Droplet."
  type        = string
}

variable "resize_disk" {
  description = "Whether DigitalOcean should expand the root disk when resizing the Droplet. Keep true unless compute-only reversible resizing is explicitly approved."
  type        = bool
  default     = true
}

variable "droplet_image" {
  description = "Image ID or slug matching the existing Droplet's operating system; ignored for updates during adoption."
  type        = string
}

variable "vpc_uuid" {
  description = "UUID of the existing DigitalOcean VPC."
  type        = string

  validation {
    condition     = can(regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$", var.vpc_uuid))
    error_message = "vpc_uuid must be a lowercase UUID."
  }
}

variable "ipv6_enabled" {
  description = "Whether IPv6 is enabled on the existing Droplet."
  type        = bool
  default     = false
}

variable "monitoring_enabled" {
  description = "Whether the DigitalOcean monitoring agent is enabled."
  type        = bool
  default     = true
}

variable "backups_enabled" {
  description = "Whether DigitalOcean automated Droplet backups are enabled."
  type        = bool
  default     = false
}

variable "tags" {
  description = "Existing and desired Droplet tags in addition to the required BoardBuddy tags."
  type        = set(string)
  default     = []
}

variable "ssh_key_fingerprints" {
  description = "Fingerprints of existing DigitalOcean SSH keys retained for safe future replacement."
  type        = set(string)

  validation {
    condition = (
      length(var.ssh_key_fingerprints) > 0 &&
      alltrue([for fingerprint in var.ssh_key_fingerprints : can(regex("^(?:[0-9a-f]{2}:){15}[0-9a-f]{2}$", fingerprint))])
    )
    error_message = "ssh_key_fingerprints must contain at least one lowercase MD5-style DigitalOcean SSH fingerprint."
  }
}

variable "known_firewall_id" {
  description = "Existing shared firewall ID recorded for audit only; it is deliberately not managed by this stack yet."
  type        = string
  default     = ""
}

variable "known_project_id" {
  description = "Existing DigitalOcean project ID recorded for audit only."
  type        = string
  default     = ""
}
