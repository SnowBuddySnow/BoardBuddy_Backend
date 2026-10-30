# Terraform 1.12.2 serializes these address-keyed maps in unspecified order:
# https://github.com/hashicorp/terraform/blob/v1.12.2/internal/states/statefile/version4.go#L574
# Sort only check-result collections; retain every value, status and other array.
# Invoke with jq -S and pipe directly to a checksum tool, never public logs.
if has("check_results") and (.check_results | type) == "array" then
  .check_results |= (
    map(
      if has("objects") and (.objects | type) == "array" then
        .objects |= sort_by(.object_addr)
      else . end
    ) | sort_by(.object_kind, .config_addr)
  )
else . end
