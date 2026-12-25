"""Typed exception hierarchy for roadbooker."""


class RoadbookerError(Exception):
    """Base exception for all roadbooker errors."""


class InputError(RoadbookerError):
    """Invalid or empty GPX input, malformed coordinates, or bad CLI values."""


class OsmError(RoadbookerError):
    """OSM API query failure (caught and degraded to warning in pipeline)."""


class ImageryError(RoadbookerError):
    """Tile fetch or AI vision failure (caught and degraded to warning in pipeline)."""


class RenderError(RoadbookerError):
    """Unrecoverable SVG generation or validation failure."""
