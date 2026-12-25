"""Frozen configuration dataclasses — A5 layout metrics and FIA 2022 color palette."""

from dataclasses import dataclass, field


@dataclass(frozen=True)
class LayoutMetrics:
    """A5 portrait in millimeters (1 SVG unit == 1 mm)."""

    page_w_mm: float = 148.0
    page_h_mm: float = 210.0
    margin_left_mm: float = 7.0
    margin_right_mm: float = 7.0
    margin_top_mm: float = 8.0       # Upper binding margin (FIA 5.3)
    margin_bottom_mm: float = 10.0
    header_h_mm: float = 14.0
    row_h_mm: float = 32.0
    max_rows_per_page: int = 5
    footer_h_mm: float = 18.0
    col_distance_w_mm: float = 40.0
    col_diagram_w_mm: float = 47.0
    col_description_w_mm: float = 47.0

    def __post_init__(self) -> None:
        horizontal = (
            self.margin_left_mm
            + self.col_distance_w_mm
            + self.col_diagram_w_mm
            + self.col_description_w_mm
            + self.margin_right_mm
        )
        if abs(horizontal - self.page_w_mm) > 1e-6:
            raise ValueError(
                f"Horizontal sum must equal {self.page_w_mm} mm, got {horizontal}"
            )
        vertical = (
            self.margin_top_mm
            + self.header_h_mm
            + (self.max_rows_per_page * self.row_h_mm)
            + self.footer_h_mm
            + self.margin_bottom_mm
        )
        if abs(vertical - self.page_h_mm) > 1e-6:
            raise ValueError(
                f"Vertical sum must equal {self.page_h_mm} mm, got {vertical}"
            )


@dataclass(frozen=True)
class ColorPalette:
    background: str = "#FFFFFF"
    grid_stroke: str = "#000000"
    text_primary: str = "#000000"
    text_muted: str = "#555555"
    track_blue: str = "#0055CC"
    distance_blue_bg: str = "#DCEBFF"
    short_green_bg: str = "#C8F5C8"
    danger_red: str = "#D40000"
    danger_light_red: str = "#FFD6D6"
    speed_orange: str = "#F57C00"
    speed_green: str = "#2E7D32"
    cp_pink: str = "#E91E63"
    cp_light_pink: str = "#FCE4EC"
    sand_yellow: str = "#FFF176"
    water_blue: str = "#64B5F6"
    wp_cyan: str = "#00BCD4"
    wp_light_yellow: str = "#FFF9C4"


@dataclass(frozen=True)
class RoadbookConfig:
    use_osm: bool = True
    osm_search_radius_m: float = 500.0
    osm_bbox_margin_ratio: float = 0.25
    simplify_tolerance_m: float = 25.0
    turn_threshold_deg: float = 25.0
    simple_turn_threshold_deg: float = 75.0
    steep_grade_pct: float = 12.0
    min_event_spacing_m: float = 100.0
    short_distance_rule_m: float = 300.0
    single_box_max_m: float = 400.0
    marginal_start: int = 1
    pages_per_stage: int | None = None
    enable_imagery: bool = False
    imagery_source: str = "esri"
    imagery_cache_dir: str = "./cache/imagery"
    ai_provider: str = "none"
    osm_provider: str = "overpass"
    osm_junction_radius_m: float = 50.0
    osm_snap_radius_m: float = 120.0
    osm_landmark_radius_m: float = 180.0
    surface_hysteresis_m: float = 150.0
    osm_cache_dir: str = "./cache/osm"
    overpass_url: str = "https://overpass-api.de/api/interpreter"
    overpass_timeout_s: float = 20.0
    auto_rally_zones: bool = False
    layout: LayoutMetrics = field(default_factory=LayoutMetrics)
    colors: ColorPalette = field(default_factory=ColorPalette)
