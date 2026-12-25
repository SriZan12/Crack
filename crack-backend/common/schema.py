def mobile_contract(result, **kwargs):
    """Keep generated Kotlin IDs at 64 bits, including path and cursor parameters."""

    def fix(name, schema):
        if schema.get("type") == "integer" and (
            name in {"id", "before", "next_before", "after", "next_after", "position", "revision"}
            or name.endswith("_id")
        ):
            schema["format"] = "int64"

    for path, methods in result.get("paths", {}).items():
        for op in methods.values():
            for field in op.get("parameters", []):
                fix(field["name"], field["schema"])
            if path.endswith("/hidden/") or "/hidden/" in path or "/reports/" in path:
                tag = "Safety"
            elif "/auth/" in path or path.endswith("/me/") or "/users/" in path:
                tag = "Identity"
            else:
                tag = "Conversations"
            op["tags"] = [tag]
    for name, obj in result["components"]["schemas"].items():
        for key, schema in obj.get("properties", {}).items():
            fix(key, schema)
        if name in {"Profile", "Root", "Line"}:
            # Null values and defaulted fields still have keys on every response.
            obj["required"] = sorted(obj["properties"])
        if name.endswith("Request"):
            obj["additionalProperties"] = False
        if name == "PatchedUpdateRequest":
            obj["minProperties"] = 1
        if name in {"TargetInputRequest", "ReportInputRequest"}:
            obj["oneOf"] = [{"required": ["crack_id"]}, {"required": ["dish_id"]}]
    return result
