package com.anonymousx97.ophis.py

import com.anonymousx97.ophis.service.ScreenSnapshot
import com.anonymousx97.ophis.service.SnapshotEntry
import org.json.JSONArray
import org.json.JSONObject

/** Encodes [ScreenSnapshot] and [SnapshotEntry] trees into JSON for Python SDK calls. */
internal object SnapshotEncoder {

    fun encode(snap: ScreenSnapshot, includeRef: Boolean): JSONObject {
        val obj = JSONObject()
            .put("truncated", snap.truncated)
            .put("count", snap.count)
        snap.packageName?.let { obj.put("package", it) }
        val flat = snap.nodes
        if (flat != null) {
            val arr = JSONArray()
            for (entry in flat) {
                arr.put(encodeEntry(entry, snap.packageName, includeChildren = false, includeRef = includeRef))
            }
            obj.put("nodes", arr)
        } else {
            snap.root?.let { root ->
                obj.put("root", encodeEntry(root, snap.packageName, includeChildren = true, includeRef = includeRef))
            }
        }
        return obj
    }

    private fun encodeEntry(
        entry: SnapshotEntry,
        rootPackage: String?,
        includeChildren: Boolean,
        includeRef: Boolean
    ): JSONObject {
        val obj = JSONObject().put("depth", entry.depth)
        if (includeRef) {
            entry.ref?.let { obj.put("ref", it) }
            if (!includeChildren) entry.parentRef?.let { obj.put("parent", it) }
        }
        entry.viewId?.let { obj.put("id", it) }
        entry.className?.let { obj.put("class", it) }
        if (!entry.packageName.isNullOrEmpty() && entry.packageName != rootPackage) {
            obj.put("pkg", entry.packageName)
        }
        entry.text?.let { obj.put("text", it) }
        entry.contentDesc?.let { obj.put("desc", it) }
        entry.hintText?.let { obj.put("hint", it) }
        obj.put(
            "bounds",
            JSONObject()
                .put("left", entry.bounds.left)
                .put("top", entry.bounds.top)
                .put("right", entry.bounds.right)
                .put("bottom", entry.bounds.bottom)
        )
        if (entry.actions.isNotEmpty()) {
            val actions = JSONArray()
            for (actionId in entry.actions) actions.put(actionId)
            obj.put("actions", actions)
        }
        if (entry.isClickable) obj.put("clickable", true)
        if (entry.isLongClickable) obj.put("longClickable", true)
        if (entry.isEditable) obj.put("editable", true)
        if (entry.isScrollable) obj.put("scrollable", true)
        if (entry.isFocusable) obj.put("focusable", true)
        if (entry.isFocused) obj.put("focused", true)
        if (entry.isCheckable) obj.put("checkable", true)
        if (entry.isChecked) obj.put("checked", true)
        if (entry.isSelected) obj.put("selected", true)
        if (entry.isPassword) obj.put("password", true)
        obj.put("enabled", entry.isEnabled)
        obj.put("visible", entry.isVisible)
        if (includeChildren && entry.children.isNotEmpty()) {
            val children = JSONArray()
            for (child in entry.children) {
                children.put(encodeEntry(child, rootPackage, includeChildren = true, includeRef = includeRef))
            }
            obj.put("children", children)
        }
        return obj
    }
}
