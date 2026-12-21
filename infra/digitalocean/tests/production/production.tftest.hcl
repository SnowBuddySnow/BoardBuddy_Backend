mock_provider "digitalocean" {}

# Deliberately no test-file variables: those override CLI var files and would
# mask a wrong operator configuration. Run with -var-file=production.tfvars.example
# and -test-directory=tests/production; only the mocked provider is invoked.

run "production_adoption_contract" {
  command = plan

  assert {
    condition     = var.environment == "production" && var.existing_droplet_id == "596061416"
    error_message = "Production configuration must identify the inventoried production Droplet, not staging."
  }

  assert {
    condition = (
      length(regexall("(?m)^key\\s*=\\s*\"boardbuddy/production/terraform\\.tfstate\"\\s*$", file("${path.root}/production.backend.hcl.example"))) == 1 &&
      length(regexall("(?m)^key\\s*=", file("${path.root}/production.backend.hcl.example"))) == 1
    )
    error_message = "The production backend example must contain exactly one key for production, never staging."
  }

  assert {
    condition     = digitalocean_droplet.app.name == "boardbuddy-prod"
    error_message = "Production adoption must not rename the existing Droplet."
  }

  assert {
    condition     = digitalocean_droplet.app.region == "sgp1" && digitalocean_droplet.app.vpc_uuid == "48c16264-839e-466d-8321-6db37edb812c"
    error_message = "Production adoption must preserve the existing region and VPC."
  }

  assert {
    condition     = digitalocean_droplet.app.size == "s-2vcpu-4gb"
    error_message = "Production adoption must preserve its 2-vCPU, 4-GB size, not staging's size."
  }

  assert {
    condition     = digitalocean_droplet.app.resize_disk == true
    error_message = "Production configuration must preserve the provider default resize_disk = true to avoid drift."
  }

  assert {
    condition     = digitalocean_droplet.app.ipv6 == true
    error_message = "Production already has IPv6 enabled; adoption must preserve it."
  }

  assert {
    condition     = digitalocean_droplet.app.monitoring == true && digitalocean_droplet.app.backups == false
    error_message = "Production adoption must preserve monitoring without enabling paid Droplet backups."
  }

  assert {
    condition     = digitalocean_droplet.app.image == "235153036"
    error_message = "Production configuration must record the inventoried image ID."
  }

  assert {
    condition     = toset(digitalocean_droplet.app.ssh_keys) == toset(["a3:4f:49:53:2a:88:72:94:47:2d:5c:3b:59:53:25:56"])
    error_message = "Production configuration must record the registered BoardBuddy SSH key."
  }

  assert {
    condition     = toset(digitalocean_droplet.app.tags) == toset(["boardbuddy", "prod", "production", "terraform"])
    error_message = "Production configuration must retain prod and include only the required management tags."
  }

  assert {
    condition     = output.unmanaged_firewall_id == "7540b32e-4dc5-43de-b248-725900713ce9" && output.project_id == "b84a8128-3281-4317-bc21-2cf71e2e28c3"
    error_message = "The existing shared firewall and project must remain explicitly recorded as unmanaged."
  }
}
