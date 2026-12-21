mock_provider "digitalocean" {}

# Deliberately no test-file variables: those override CLI var files and would
# mask a wrong operator configuration. Run with -var-file=terraform.tfvars.example
# and -test-directory=tests/staging; only the mocked provider is invoked.

run "staging_example_contract" {
  command = plan

  assert {
    condition     = var.environment == "staging" && var.existing_droplet_id == "580147022"
    error_message = "Staging configuration must identify the inventoried staging Droplet, not production."
  }

  assert {
    condition = (
      length(regexall("(?m)^key\\s*=\\s*\"boardbuddy/staging/terraform\\.tfstate\"\\s*$", file("${path.root}/backend.hcl.example"))) == 1 &&
      length(regexall("(?m)^key\\s*=", file("${path.root}/backend.hcl.example"))) == 1
    )
    error_message = "The staging backend example must contain exactly one key for staging, never production."
  }

  assert {
    condition     = digitalocean_droplet.app.name == "boardbuddy-stg"
    error_message = "Staging configuration must not rename the existing Droplet."
  }

  assert {
    condition     = digitalocean_droplet.app.region == "sgp1" && digitalocean_droplet.app.vpc_uuid == "48c16264-839e-466d-8321-6db37edb812c"
    error_message = "Staging configuration must preserve the existing region and VPC."
  }

  assert {
    condition     = digitalocean_droplet.app.size == "s-1vcpu-2gb"
    error_message = "Staging example configuration must target the approved 1-vCPU, 2-GB size (s-1vcpu-2gb)."
  }

  assert {
    condition     = digitalocean_droplet.app.resize_disk == false
    error_message = "Staging example configuration must disable permanent disk expansion (resize_disk = false)."
  }

  assert {
    condition     = digitalocean_droplet.app.ipv6 == false
    error_message = "Staging configuration must preserve the current disabled IPv6 state."
  }

  assert {
    condition     = digitalocean_droplet.app.monitoring == true && digitalocean_droplet.app.backups == false
    error_message = "Staging configuration must preserve monitoring without enabling paid Droplet backups."
  }

  assert {
    condition     = digitalocean_droplet.app.image == "ubuntu-24-04-x64"
    error_message = "Staging configuration must record the inventoried Ubuntu 24.04 image slug."
  }

  assert {
    condition     = toset(digitalocean_droplet.app.ssh_keys) == toset(["a3:4f:49:53:2a:88:72:94:47:2d:5c:3b:59:53:25:56"])
    error_message = "Staging configuration must retain the registered BoardBuddy SSH key."
  }

  assert {
    condition     = toset(digitalocean_droplet.app.tags) == toset(["boardbuddy", "staging", "stg", "terraform"])
    error_message = "Staging configuration must retain stg and include only the required management tags."
  }

  assert {
    condition     = output.unmanaged_firewall_id == "7540b32e-4dc5-43de-b248-725900713ce9" && output.project_id == "b84a8128-3281-4317-bc21-2cf71e2e28c3"
    error_message = "The existing shared firewall and project must remain explicitly recorded as unmanaged."
  }
}
