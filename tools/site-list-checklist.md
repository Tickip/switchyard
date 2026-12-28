# Site list device acceptance (#9)

Use a disposable/emulator site list; don't use real credentials or private
addresses. The JVM tests exercise filters, groups, stable IDs, order and file
format, but cannot establish native drag or accessibility behavior.

- Open the picker with 1, 7, 8, and 200 entries; search appears at 8. Verify name,
  address and group matches, case-insensitive search, empty results, and clearing
  search. Opening a filtered site must select that exact site's ID.
- Assign two sites to an optional group using the row menu; verify group labels,
  All groups, Ungrouped, group selection and matching search. Remove a group's
  last member by clearing its group name; the picker should safely return to All
  groups if the selected group disappears. Save an unrelated site edit; group
  persists. Cancel an edit; nothing changes.
- Hold the six-dot handle and drag both upward/downward, including beyond visible
  rows via edge autoscroll. Confirm only the source changes position, all other
  IDs keep relative order, and moving never opens the page. Cancel/drop outside
  the list; order must not change. Close/reopen picker to verify persistence.
- Search or filter to one group. Drag handles and move actions are absent and the
  clear-filter explanation is visible; clear both to restore them. No hidden
  sites are moved as a side effect.
- With TalkBack and keyboard navigation, use each row's move handle or three-dot
  menu, Move up/down, then read the resulting position announcement and verify
  current site remains explicitly labeled. Navigate at 200% font in portrait
  and landscape (check keyboard resize and list scrolling).
- Complete export/import (add and replace) restores groups for imported entries;
  older format-1 lists without groups still load. Sanitized share displays only
  origins, never group or site names. Existing storage/profile ID, permissions
  and credentials stay with the same known site when grouping or moving it.
