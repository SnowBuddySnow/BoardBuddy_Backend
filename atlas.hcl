variable "allow_destructive" {
  type    = bool
  default = false
}

diff {
  skip {
    drop_schema        = !var.allow_destructive
    drop_table         = !var.allow_destructive
    drop_column        = !var.allow_destructive
    drop_foreign_key   = !var.allow_destructive
    drop_index         = !var.allow_destructive
    drop_view          = !var.allow_destructive
    modify_column      = !var.allow_destructive
    modify_foreign_key = !var.allow_destructive
    modify_index       = !var.allow_destructive
    modify_table       = !var.allow_destructive
    rename_constraint  = !var.allow_destructive
  }
}

lint {
  review = ALWAYS

  destructive {
    error = !var.allow_destructive
  }
}

env "local" {
  src     = "file://src/main/resources/db/schema"
  url     = getenv("ATLAS_DB_URL")
  dev     = "docker://mysql/8.4/dev"
  exclude = ["atlas_schema_revisions", "flyway_schema_history"]
}

env "deploy" {
  src     = "file://src/main/resources/db/schema"
  url     = getenv("ATLAS_DB_URL")
  dev     = getenv("ATLAS_DEV_DB_URL")
  exclude = ["atlas_schema_revisions", "flyway_schema_history"]
}
