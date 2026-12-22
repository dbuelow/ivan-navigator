package app.ivan.core.gpx

/** Text for XML content and attributes. */
fun escapeXml(s: String): String = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
