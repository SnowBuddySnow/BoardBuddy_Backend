resource "digitalocean_droplet" "app" {
  name       = var.droplet_name
  region     = var.region
  size       = var.droplet_size
  image      = var.droplet_image
  vpc_uuid   = var.vpc_uuid
  ipv6       = var.ipv6_enabled
  monitoring = var.monitoring_enabled
  backups    = var.backups_enabled
  ssh_keys   = var.ssh_key_fingerprints
  tags       = local.droplet_tags

  lifecycle {
    prevent_destroy = true

    # These creation-time fields cannot be reconstructed safely from the UI.
    # Keep them unchanged while the existing Droplet is adopted. Remove an
    # entry only after its imported state and replacement impact are reviewed.
    ignore_changes = [image, ssh_keys, user_data, volume_ids]
  }
}
