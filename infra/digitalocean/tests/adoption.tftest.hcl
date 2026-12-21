mock_provider "digitalocean" {}

variables {
  environment         = "staging"
  existing_droplet_id = "580147022"
  droplet_name        = "boardbuddy-stg"
  region              = "sgp1"
  droplet_size        = "s-1vcpu-2gb"
  resize_disk         = false
  droplet_image       = "ubuntu-24-04-x64"
  vpc_uuid            = "48c16264-839e-466d-8321-6db37edb812c"
  tags                = ["stg"]
  ssh_key_fingerprints = [
    "a3:4f:49:53:2a:88:72:94:47:2d:5c:3b:59:53:25:56",
  ]
  known_firewall_id = "7540b32e-4dc5-43de-b248-725900713ce9"
  known_project_id  = "b84a8128-3281-4317-bc21-2cf71e2e28c3"
}

run "staging_adoption_contract" {
  command = plan

  assert {
    condition     = digitalocean_droplet.app.name == "boardbuddy-stg"
    error_message = "The staging state must target the inventoried Droplet name."
  }

  assert {
    condition     = digitalocean_droplet.app.region == "sgp1"
    error_message = "The adopted Droplet must remain in SGP1."
  }

  assert {
    condition     = digitalocean_droplet.app.size == "s-1vcpu-2gb"
    error_message = "The staging configuration must target the approved 1-vCPU, 2-GB size (s-1vcpu-2gb)."
  }

  assert {
    condition     = digitalocean_droplet.app.resize_disk == false
    error_message = "The staging resize must keep the 25 GB root disk reversible (resize_disk = false)."
  }

  assert {
    condition     = digitalocean_droplet.app.ipv6 == false
    error_message = "Initial adoption must preserve the current disabled IPv6 state."
  }

  assert {
    condition     = digitalocean_droplet.app.backups == false
    error_message = "Initial adoption must describe the current backup state without enabling a paid feature."
  }

  assert {
    condition     = toset(digitalocean_droplet.app.ssh_keys) == toset(["a3:4f:49:53:2a:88:72:94:47:2d:5c:3b:59:53:25:56"])
    error_message = "The adopted Droplet must retain the inventoried BoardBuddy SSH key."
  }

  assert {
    condition     = toset(digitalocean_droplet.app.tags) == toset(["boardbuddy", "staging", "stg", "terraform"])
    error_message = "The adopted Droplet must retain its staging tag and receive management tags."
  }

  assert {
    condition     = output.unmanaged_firewall_id == "7540b32e-4dc5-43de-b248-725900713ce9"
    error_message = "The shared firewall must remain explicitly recorded as unmanaged during adoption."
  }
}
