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
    modify_column      = !var.allow_destructive
    modify_foreign_key = !var.allow_destructive
    modify_index       = !var.allow_destructive
    rename_constraint  = !var.allow_destructive
  }
}

env "ci" {
  dev     = "docker://mysql/8.4/dev"
  exclude = ["atlas_schema_revisions", "flyway_schema_history"]
  schema {
    src = "file://src/main/resources/db/schema"
  }
}

env "local" {
  url     = getenv("ATLAS_DB_URL")
  dev     = "docker://mysql/8.4/dev"
  exclude = ["atlas_schema_revisions", "flyway_schema_history"]
  schema {
    src = "file://src/main/resources/db/schema"
  }
}

env "deploy" {
  url     = getenv("ATLAS_DB_URL")
  dev     = "docker://mysql/8.4/dev"
  exclude = ["atlas_schema_revisions", "flyway_schema_history"]
  schema {
    src = "file://src/main/resources/db/schema"
  }
}
