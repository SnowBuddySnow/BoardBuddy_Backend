[.resource_changes[]? | select(.change.actions != ["no-op"])] as $changes
| if ($changes | length) == 0 then
    "No infrastructure changes."
  else
    ($changes[] |
      . as $resource |
      "\($resource.change.actions | join(","))\t\($resource.address)",
      (if $resource.address == "digitalocean_droplet.app" then
        $resource.change as $change
        | ["name", "region", "size", "resize_disk", "vpc_uuid", "ipv6", "monitoring", "backups", "graceful_shutdown", "tags"] as $fields
        | ($fields[] as $field
           | select($change.before[$field] != $change.after[$field])
           | "  \($field): \($change.before[$field] | tojson) -> \($change.after[$field] | tojson)"),
          ([((($change.before // {}) | keys) + (($change.after // {}) | keys) | unique)[] as $field
            | select(($fields | index($field)) == null)
            | select($change.before[$field] != $change.after[$field])
            | $field] as $unlisted
           | if ($unlisted | length) > 0 then
               "  other changed fields (values omitted): \($unlisted | join(", "))"
             else empty end)
       else empty end))
  end
