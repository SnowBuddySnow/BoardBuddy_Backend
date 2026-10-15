terraform {
  required_version = ">= 1.12.0, < 2.0.0"

  required_providers {
    digitalocean = {
      source  = "digitalocean/digitalocean"
      version = "2.102.0"
    }
  }

  # Cloudflare R2 is S3-compatible. Supply the bucket, endpoint, and
  # environment-specific key through backend.hcl; scoped R2 credentials stay
  # in the standard AWS_ACCESS_KEY_ID and AWS_SECRET_ACCESS_KEY variables.
  backend "s3" {}
}
