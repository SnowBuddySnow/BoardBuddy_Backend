output "droplet_id" {
  description = "Numeric ID of the adopted DigitalOcean Droplet."
  value       = digitalocean_droplet.app.id
}

output "public_ip" {
  description = "Current public IPv4 address. This is not yet a Reserved IP."
  value       = digitalocean_droplet.app.ipv4_address
}

output "private_ip" {
  description = "Private VPC IPv4 address."
  value       = digitalocean_droplet.app.ipv4_address_private
}

output "ssh_command" {
  description = "Convenience command using the current root account during the adoption phase."
  value       = "ssh root@${digitalocean_droplet.app.ipv4_address}"
}

output "unmanaged_firewall_id" {
  description = "Shared firewall intentionally kept outside this state during initial adoption."
  value       = var.known_firewall_id
}

output "project_id" {
  description = "DigitalOcean project containing the Droplet."
  value       = var.known_project_id
}
