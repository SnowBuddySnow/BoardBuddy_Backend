resource "digitalocean_droplet" "app" {
  name        = var.droplet_name
  region      = var.region
  size        = var.droplet_size
  resize_disk = var.resize_disk
  image       = var.droplet_image
  vpc_uuid    = var.vpc_uuid
  ipv6        = var.ipv6_enabled
  monitoring  = var.monitoring_enabled
  backups     = var.backups_enabled
  ssh_keys    = var.ssh_key_fingerprints
  tags        = local.droplet_tags

  lifecycle {
    prevent_destroy = true

    # Creation-time fields cannot be reconstructed safely from the UI. The
    # provider also defaults the deletion-only graceful_shutdown field to false
    # after import; preserve its unrecorded value rather than normalize it.
    # Remove an entry only after its imported state and impact are reviewed.
    ignore_changes = [image, ssh_keys, user_data, volume_ids, graceful_shutdown]
  }
}
