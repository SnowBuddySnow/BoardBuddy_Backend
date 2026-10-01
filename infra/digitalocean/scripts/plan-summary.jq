[.resource_changes[]? | select(.change.actions != ["no-op"])] as $changes
| if ($changes | length) == 0 then
    "No infrastructure changes."
  else
    ($changes[] |
      . as $resource |
      "\($resource.change.actions | join(","))\t\($resource.address)",
      (if $resource.address == "digitalocean_droplet.app" then
        $resource.change as $change
        | ["name", "region", "size", "vpc_uuid", "ipv6", "monitoring", "backups", "tags"][] as $field
        | select($change.before[$field] != $change.after[$field])
        | "  \($field): \($change.before[$field] | tojson) -> \($change.after[$field] | tojson)"
       else empty end))
  end
