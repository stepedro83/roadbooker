"""Pagination & geometry layout for roadbook pages."""

import logging

from roadbooker.config import RoadbookConfig
from roadbooker.models import BoxRect, RoadbookElement, RoadbookPage, RoadbookRow, Stage

log = logging.getLogger(__name__)


def format_km(value_km: float) -> str:
    """European comma, 2 decimals: 12.3 -> "12,30"."""
    return f"{value_km:.2f}".replace(".", ",")


def paginate_stage(
    stage: Stage,
    elements: list[RoadbookElement],
    config: RoadbookConfig,
) -> list[RoadbookPage]:
    """Paginate elements into A5 pages (max rows per page)."""
    layout = config.layout
    max_rows = layout.max_rows_per_page
    n_elements = len(elements)

    # Compute 300 m rule over the full element sequence before page-cap slicing
    short_next_flags = [
        (i + 1 < n_elements)
        and ((elements[i + 1].cum_km - elements[i].cum_km) * 1000.0 < config.short_distance_rule_m)
        for i in range(n_elements)
    ]
    short_prev_flags = [
        (i > 0)
        and ((elements[i].cum_km - elements[i - 1].cum_km) * 1000.0 < config.short_distance_rule_m)
        for i in range(n_elements)
    ]

    # Chunk elements into pages
    chunks: list[list[tuple[int, RoadbookElement]]] = [
        [(idx, elements[idx]) for idx in range(start, min(start + max_rows, n_elements))]
        for start in range(0, n_elements, max_rows)
    ]
    if config.pages_per_stage is not None:
        chunks = chunks[: config.pages_per_stage]

    # Build rows per page
    pages_rows: list[list[RoadbookRow]] = []
    for chunk in chunks:
        rows: list[RoadbookRow] = []
        for r, (global_idx, el) in enumerate(chunk):
            row_y = layout.margin_top_mm + layout.header_h_mm + r * layout.row_h_mm
            distance_box = BoxRect(
                layout.margin_left_mm, row_y, layout.col_distance_w_mm, layout.row_h_mm
            )
            diagram_box = BoxRect(
                layout.margin_left_mm + layout.col_distance_w_mm,
                row_y,
                layout.col_diagram_w_mm,
                layout.row_h_mm,
            )
            description_box = BoxRect(
                layout.margin_left_mm + layout.col_distance_w_mm + layout.col_diagram_w_mm,
                row_y,
                layout.col_description_w_mm,
                layout.row_h_mm,
            )
            rows.append(
                RoadbookRow(
                    marginal_number=config.marginal_start + global_idx,
                    cum_km_display=format_km(el.cum_km),
                    rel_km_display=format_km(el.rel_km),
                    element=el,
                    short_next_arrow=short_next_flags[global_idx],
                    short_prev_highlight=short_prev_flags[global_idx],
                    distance_box=distance_box,
                    diagram_box=diagram_box,
                    description_box=description_box,
                )
            )
        pages_rows.append(rows)

    # Build pages
    pages: list[RoadbookPage] = []
    total_pages = len(pages_rows)
    for page_idx, rows in enumerate(pages_rows):
        if not rows:
            continue
        last = rows[-1]
        pages.append(
            RoadbookPage(
                page_number=page_idx + 1,
                total_pages=total_pages,
                stage_index=stage.index,
                stage_name=stage.name,
                stage_distance_display=format_km(stage.distance_km),
                ss_display=format_km(stage.ss_km),
                rows=tuple(rows),
                footer_cum_display=last.cum_km_display,
                footer_rel_display=last.rel_km_display,
                footer_marginal=last.marginal_number,
                imagery=stage.imagery,
            )
        )

    return pages
