import { ReactNode, useState, useEffect, useRef } from 'react';
import { ChevronLeft, ChevronRight, ChevronsLeft, ChevronsRight, ChevronsUpDown, ChevronUp, ChevronDown, Search, SlidersHorizontal, X } from 'lucide-react';
import './DataTable.css';

export interface Column<T> {
  header: string;
  accessor?: keyof T;
  render?: (item: T) => ReactNode;
  width?: string;
  /**
   * Backend sort field for this column (the entity property the API sorts on,
   * e.g. `'name'` or `'application.name'`). Present ⇒ the header is clickable
   * and sorting is delegated to the server. Omit for columns the API cannot
   * order by (computed/aggregated cells, action buttons).
   */
  sortKey?: string;
  /**
   * Clicks anywhere in this column's cells never reach `onRowClick` — for checkbox and action
   * cells, where a click means "select" or "act", not "open the row".
   */
  stopRowClick?: boolean;
}

export type SortDirection = 'asc' | 'desc';

export interface SortState {
  key: string;
  direction: SortDirection;
}

/**
 * Serialize a sort state into the `field,dir` query parameter every paginated
 * endpoint accepts (parsed server-side by `PageableUtil`). Returns `undefined`
 * when unsorted so the caller omits the param and the endpoint's default order
 * applies.
 */
export function sortParam(sort: SortState | null | undefined): string | undefined {
  return sort ? `${sort.key},${sort.direction}` : undefined;
}

/**
 * Advance a column through the header-click cycle: unsorted → asc → desc →
 * unsorted (back to the endpoint's default order).
 */
export function nextSort(current: SortState | null | undefined, key: string): SortState | null {
  if (!current || current.key !== key) return { key, direction: 'asc' };
  if (current.direction === 'asc') return { key, direction: 'desc' };
  return null;
}

export interface PaginationInfo {
  page: number;
  pageSize: number;
  total: number;
  totalPages: number;
}

interface DataTableProps<T> {
  columns: Column<T>[];
  data: T[];
  loading: boolean;
  pagination: PaginationInfo;
  onPageChange: (page: number) => void;
  onPageSizeChange: (pageSize: number) => void;
  onSearchChange: (search: string) => void;
  /**
   * Text the search box starts with — a restored search. Read once on mount; the page already holds
   * the same value in its own state, so no search callback fires for it.
   */
  initialSearch?: string;
  searchPlaceholder?: string;
  /** Render the search box. Off for tables whose endpoint has no text search — a search box that
   *  silently ignores input is worse than none. The placeholder is kept for when search is re-enabled. */
  searchable?: boolean;
  emptyMessage?: string;
  idAccessor: keyof T;
  onRowClick?: (item: T) => void;
  /** Zone 2 — inline filter controls rendered to the right of the search box. */
  headerChildren?: ReactNode;
  /** Zone 3 — advanced-filter fields shown in the collapsible panel below the toolbar.
   *  When provided, an "Advanced" toggle appears; the panel stages changes until Apply. */
  advancedFilters?: ReactNode;
  /** Number of active advanced filters. Drives the presence dot on the Advanced toggle
   *  (>0 shows the dot); the chips below the toolbar carry the per-filter detail. */
  advancedActiveCount?: number;
  /** Active-filter chips shown under the toolbar so a collapsed filter is never invisible. */
  filterChips?: FilterChip[];
  /** Apply the staged advanced filters (the panel's footer button). */
  onApplyAdvanced?: () => void;
  /** Clear every filter across all zones (chip-row link + panel footer). */
  onClearFilters?: () => void;
  /** Disable the Apply button (e.g. no staged changes). */
  applyDisabled?: boolean;
  /** Current sort, or null for the endpoint's default order. */
  sort?: SortState | null;
  /** Required alongside `sortKey` columns to make headers interactive. */
  onSortChange?: (sort: SortState | null) => void;
}

/** One active-filter chip: a human label and how to remove just that filter. */
export interface FilterChip {
  key: string;
  label: string;
  onRemove: () => void;
}

export default function DataTable<T>({
  columns,
  data,
  loading,
  pagination,
  onPageChange,
  onPageSizeChange,
  onSearchChange,
  initialSearch = '',
  searchPlaceholder = 'Search...',
  searchable = true,
  emptyMessage = 'No data found',
  idAccessor,
  onRowClick,
  headerChildren,
  advancedFilters,
  advancedActiveCount = 0,
  filterChips,
  onApplyAdvanced,
  onClearFilters,
  applyDisabled,
  sort,
  onSortChange,
}: DataTableProps<T>) {
  const [searchValue, setSearchValue] = useState(initialSearch);
  const [debouncedSearch, setDebouncedSearch] = useState(initialSearch);
  const [advancedOpen, setAdvancedOpen] = useState(false);
  const searchInputRef = useRef<HTMLInputElement>(null);
  const wasFocusedRef = useRef(false);
  const tableWrapperRef = useRef<HTMLDivElement>(null);
  const [overflowing, setOverflowing] = useState(false);

  // The Actions column is pinned to the right edge of the scrolling wrapper (see
  // .dt-col-pinned), so it can never be scrolled out of reach on a narrow screen. Its left edge
  // only shows a divider while the table is actually wider than the wrapper.
  const lastColumn = columns[columns.length - 1];
  const pinLast = columns.length > 1 && !!lastColumn && (lastColumn.header === 'Actions' || lastColumn.header === '');
  useEffect(() => {
    const el = tableWrapperRef.current;
    if (!el || typeof ResizeObserver === 'undefined') return;
    const check = () => setOverflowing(el.scrollWidth > el.clientWidth + 1);
    check();
    const ro = new ResizeObserver(check);
    ro.observe(el);
    if (el.firstElementChild) ro.observe(el.firstElementChild);
    return () => ro.disconnect();
  }, []);

  // Debounce search input - only search after 3+ characters or when empty (to clear)
  useEffect(() => {
    const timer = setTimeout(() => {
      // Only trigger search if 3+ characters or empty (for clearing search)
      if (searchValue.length === 0 || searchValue.length >= 3) {
        setDebouncedSearch(searchValue);
      }
    }, 500);

    return () => clearTimeout(timer);
  }, [searchValue]);

  // Keep the latest onSearchChange in a ref so it is NOT an effect dependency.
  // Parents commonly pass a new inline callback each render; if this effect
  // depended on onSearchChange it would re-run on every render and call it —
  // and for callbacks that reset page state (e.g. `setVulnPage(0)`), that makes
  // pagination impossible (clicking page 2 immediately snaps back to page 1).
  const onSearchChangeRef = useRef(onSearchChange);
  useEffect(() => { onSearchChangeRef.current = onSearchChange; }, [onSearchChange]);

  // Fire the search callback only when the debounced value actually changes — never for the value
  // the box started with. Pages reset to page 1 when the search changes, so firing on mount would
  // throw away a restored page every time the table is revisited.
  const searchMountedRef = useRef(false);
  useEffect(() => {
    if (!searchMountedRef.current) {
      searchMountedRef.current = true;
      return;
    }
    onSearchChangeRef.current(debouncedSearch);
  }, [debouncedSearch]);

  // A restored page can point past the end once rows have gone (page 6 of what is now 2 pages).
  // Step back to the last real page instead of showing an empty table with no way to tell why.
  const onPageChangeRef = useRef(onPageChange);
  useEffect(() => { onPageChangeRef.current = onPageChange; }, [onPageChange]);
  useEffect(() => {
    if (loading) return;
    const { page, totalPages } = pagination;
    if (totalPages > 0 && page >= totalPages) {
      onPageChangeRef.current(totalPages - 1);
    } else if (totalPages === 0 && page > 0 && pagination.total === 0) {
      onPageChangeRef.current(0);
    }
  }, [loading, pagination.page, pagination.totalPages, pagination.total]);

  // "Clear all" clears everything the chip row shows — the search box (owned here), the page's
  // structured filters (via onClearFilters) and the sort. Clearing debouncedSearch fires the search
  // reset now.
  const handleClearAll = () => {
    setSearchValue('');
    setDebouncedSearch('');
    onClearFilters?.();
    if (sort) onSortChange?.(null);
  };

  // Clears the search text only (the ✕ inside the box) — distinct from "Clear all" (every filter).
  const clearSearch = () => { setSearchValue(''); setDebouncedSearch(''); };

  // Sorting is remembered between visits, so an ordering the user set weeks ago must be visible and
  // removable from the same row as the filters — a table that silently comes back reordered reads
  // as broken.
  const sortColumn = sort ? columns.find((c) => c.sortKey === sort.key) : undefined;
  const sortChipLabel = sort
    ? `Sorted by ${sortColumn?.header ?? sort.key} ${sort.direction === 'asc' ? '↑' : '↓'}`
    : null;
  const hasChips = (!!filterChips && filterChips.length > 0) || (!!sortChipLabel && !!onSortChange);

  // Track if search was active before loading started
  useEffect(() => {
    if (loading && searchInputRef.current === document.activeElement) {
      wasFocusedRef.current = true;
    }
  }, [loading]);

  // Restore focus after loading completes if input was previously focused
  useEffect(() => {
    if (!loading && wasFocusedRef.current && searchInputRef.current) {
      // Use setTimeout to ensure focus is restored after render cycle completes
      // This is especially important for Firefox which handles focus differently
      setTimeout(() => {
        if (searchInputRef.current) {
          searchInputRef.current.focus();
        }
      }, 0);
    }
  }, [loading]);

  const handleSearchChange = (e: React.ChangeEvent<HTMLInputElement>) => {
    setSearchValue(e.target.value);
    // Mark as focused when user is actively typing
    wasFocusedRef.current = true;
  };

  const handleKeyDown = (e: React.KeyboardEvent<HTMLInputElement>) => {
    // Prevent form submission on Enter key to avoid losing focus
    if (e.key === 'Enter') {
      e.preventDefault();
      // Trigger immediate search if 3+ characters
      if (searchValue.length >= 3) {
        setDebouncedSearch(searchValue);
      }
    }
  };

  const handleFocus = () => {
    wasFocusedRef.current = true;
  };

  const handleBlur = (e: React.FocusEvent<HTMLInputElement>) => {
    // Only mark as not focused if blur is not caused by a re-render
    // Check if the new focus target is outside the search input
    const relatedTarget = e.relatedTarget as HTMLElement;
    if (relatedTarget && !searchInputRef.current?.contains(relatedTarget)) {
      wasFocusedRef.current = false;
    }
  };

  const renderPageNumbers = () => {
    const pages = [];
    const { page, totalPages } = pagination;

    // Show max 5 page numbers
    let startPage = Math.max(0, page - 2);
    let endPage = Math.min(totalPages - 1, startPage + 4);

    // Adjust start if we're near the end
    if (endPage - startPage < 4) {
      startPage = Math.max(0, endPage - 4);
    }

    for (let i = startPage; i <= endPage; i++) {
      pages.push(
        <button
          key={i}
          type="button"
          onClick={() => onPageChange(i)}
          className={`pagination-number ${i === page ? 'active' : ''}`}
          disabled={loading}
        >
          {i + 1}
        </button>
      );
    }

    return pages;
  };

  return (
    <div className="data-table-container">
      {/* Search Bar */}
      <div className="data-table-header">
        {searchable && (
        <div className="search-container">
          <Search size={18} className="search-icon" />
          <input
            ref={searchInputRef}
            type="text"
            placeholder={searchPlaceholder}
            value={searchValue}
            onChange={handleSearchChange}
            onKeyDown={handleKeyDown}
            onFocus={handleFocus}
            onBlur={handleBlur}
            className="dt-search-input"
            disabled={loading}
          />
          <div className="search-actions">
            {searchValue && (
              <button
                type="button"
                className="search-action search-clear"
                onClick={clearSearch}
                aria-label="Clear search"
              >
                <X size={16} />
              </button>
            )}
            {advancedFilters && (
              <button
                type="button"
                className={`search-action search-advanced${advancedOpen ? ' search-advanced--open' : ''}${advancedActiveCount > 0 ? ' search-advanced--active' : ''}`}
                onClick={() => setAdvancedOpen((o) => !o)}
                aria-label="Advanced filters"
                title="Advanced filters"
                aria-expanded={advancedOpen}
                disabled={loading}
              >
                <SlidersHorizontal size={16} />
                {advancedActiveCount > 0 && <span className="search-advanced-dot" />}
              </button>
            )}
          </div>
        </div>
        )}

        {headerChildren}

        <div className="page-size-selector">
          <label>Show:</label>
          <select
            value={pagination.pageSize}
            onChange={(e) => onPageSizeChange(Number(e.target.value))}
            className="page-size-select"
            disabled={loading}
          >
            <option value={10}>10</option>
            <option value={25}>25</option>
            <option value={50}>50</option>
            <option value={100}>100</option>
          </select>
        </div>
      </div>

      {/* Active-filter chips — a second row only when filters are active, so nothing is wasted when idle. */}
      {hasChips && (
        <div className="filter-row">
          <div className="filter-chips">
            {sortChipLabel && onSortChange && (
              <span className="filter-chip filter-chip--sort">
                {sortChipLabel}
                <button
                  type="button"
                  className="filter-chip-remove"
                  onClick={() => onSortChange(null)}
                  aria-label="Remove sorting"
                  title="Remove sorting"
                >
                  <X size={13} />
                </button>
              </span>
            )}
            {(filterChips ?? []).map((chip) => (
              <span key={chip.key} className="filter-chip">
                {chip.label}
                <button
                  type="button"
                  className="filter-chip-remove"
                  onClick={chip.onRemove}
                  aria-label={`Remove ${chip.label} filter`}
                >
                  <X size={13} />
                </button>
              </span>
            ))}
            {(onClearFilters || (sort && onSortChange)) && (
              <button type="button" className="filter-chips-clear" onClick={handleClearAll}>
                Clear all
              </button>
            )}
          </div>
        </div>
      )}

      {/* Zone 3 — collapsible advanced-filter panel, dropping below the toggle */}
      {advancedFilters && advancedOpen && (
        <div className="advanced-panel">
          <div className="advanced-panel-fields">{advancedFilters}</div>
          <div className="advanced-panel-footer">
            {onClearFilters && (
              <button type="button" className="advanced-clear" onClick={handleClearAll}>
                Clear all
              </button>
            )}
            {onApplyAdvanced && (
              <button
                type="button"
                className="advanced-apply"
                onClick={() => { onApplyAdvanced(); setAdvancedOpen(false); }}
                disabled={applyDisabled}
              >
                Apply filters
              </button>
            )}
          </div>
        </div>
      )}

      {/* Table */}
      <div ref={tableWrapperRef} className={`table-wrapper${overflowing ? ' table-wrapper--overflow' : ''}`}>
        <table className="data-table">
          <thead>
            <tr>
              {columns.map((column, index) => {
                const sortable = !!column.sortKey && !!onSortChange;
                const active = sortable && sort?.key === column.sortKey;
                const direction = active ? sort!.direction : undefined;

                return (
                  <th
                    key={index}
                    className={pinLast && index === columns.length - 1 ? 'dt-col-pinned' : undefined}
                    style={column.width ? { width: column.width } : undefined}
                    aria-sort={
                      !sortable ? undefined
                        : direction === 'asc' ? 'ascending'
                        : direction === 'desc' ? 'descending'
                        : 'none'
                    }
                  >
                    {sortable ? (
                      <button
                        type="button"
                        className={`th-sort ${active ? 'active' : ''}`}
                        onClick={() => onSortChange!(nextSort(sort, column.sortKey!))}
                        disabled={loading}
                        title={`Sort by ${column.header}`}
                      >
                        {column.header}
                        {direction === 'asc' ? (
                          <ChevronUp size={14} className="th-sort-icon" />
                        ) : direction === 'desc' ? (
                          <ChevronDown size={14} className="th-sort-icon" />
                        ) : (
                          <ChevronsUpDown size={14} className="th-sort-icon idle" />
                        )}
                      </button>
                    ) : (
                      column.header
                    )}
                  </th>
                );
              })}
            </tr>
          </thead>
          <tbody>
            {loading ? (
              <tr>
                <td colSpan={columns.length} className="text-center">
                  <div className="loading-spinner">Loading...</div>
                </td>
              </tr>
            ) : data.length === 0 ? (
              <tr>
                <td colSpan={columns.length} className="text-center text-muted">
                  {emptyMessage}
                </td>
              </tr>
            ) : (
              data.map((item) => (
                <tr
                  key={String(item[idAccessor])}
                  onClick={() => onRowClick?.(item)}
                  style={onRowClick ? { cursor: 'pointer' } : undefined}
                >
                  {columns.map((column, colIndex) => (
                    <td
                      key={colIndex}
                      className={pinLast && colIndex === columns.length - 1 ? 'dt-col-pinned' : undefined}
                      onClick={column.stopRowClick ? (e) => e.stopPropagation() : undefined}
                      style={column.stopRowClick && onRowClick ? { cursor: 'default' } : undefined}
                    >
                      {column.render
                        ? column.render(item)
                        : column.accessor
                        ? String(item[column.accessor])
                        : ''}
                    </td>
                  ))}
                </tr>
              ))
            )}
          </tbody>
        </table>
      </div>

      {/* Pagination */}
      <div className="pagination-container">
        <div className="pagination-info">
          Showing {pagination.page * pagination.pageSize + 1} to{' '}
          {Math.min((pagination.page + 1) * pagination.pageSize, pagination.total)} of{' '}
          {pagination.total} entries
        </div>

        <div className="pagination-controls">
          <button
            type="button"
            onClick={() => onPageChange(0)}
            disabled={pagination.page === 0 || loading}
            className="pagination-button pagination-button--icon"
            aria-label="First page"
            title="First page"
          >
            <ChevronsLeft size={16} />
          </button>

          <button
            type="button"
            onClick={() => onPageChange(pagination.page - 1)}
            disabled={pagination.page === 0 || loading}
            className="pagination-button pagination-button--icon"
            aria-label="Previous page"
            title="Previous page"
          >
            <ChevronLeft size={16} />
          </button>

          <div className="pagination-numbers">{renderPageNumbers()}</div>

          <button
            type="button"
            onClick={() => onPageChange(pagination.page + 1)}
            disabled={pagination.page >= pagination.totalPages - 1 || loading}
            className="pagination-button pagination-button--icon"
            aria-label="Next page"
            title="Next page"
          >
            <ChevronRight size={16} />
          </button>

          <button
            type="button"
            onClick={() => onPageChange(pagination.totalPages - 1)}
            disabled={pagination.page >= pagination.totalPages - 1 || loading}
            className="pagination-button pagination-button--icon"
            aria-label="Last page"
            title="Last page"
          >
            <ChevronsRight size={16} />
          </button>
        </div>
      </div>
    </div>
  );
}
