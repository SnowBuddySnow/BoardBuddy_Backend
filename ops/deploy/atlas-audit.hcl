// Read-only schema diff. Deliberately separate from the guarded apply project.
env "audit" {
  url     = getenv("ATLAS_DB_URL")
  dev     = "docker://mysql/8.4/dev"
  exclude = ["atlas_schema_revisions", "flyway_schema_history"]
}
