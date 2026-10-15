provider "digitalocean" {}

locals {
  required_tags = toset([var.environment, "boardbuddy", "terraform"])
  droplet_tags  = sort(tolist(setunion(var.tags, local.required_tags)))
}
