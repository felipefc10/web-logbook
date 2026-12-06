// Fork addition: Excel-style filter on every column header. The button opens a list of the
// column's values (only those of the rows the other filters keep), with a search box and
// "Select all"; OK keeps the rows whose value is ticked. A right-click on a cell filters by its value.
import { createContext, useContext, useMemo, useState } from 'react';
import { gridSortModelSelector, useGridApiContext, useGridSelector } from '@mui/x-data-grid';
// MUI
import Box from '@mui/material/Box';
import Button from '@mui/material/Button';
import Checkbox from '@mui/material/Checkbox';
import IconButton from '@mui/material/IconButton';
import List from '@mui/material/List';
import ListItemButton from '@mui/material/ListItemButton';
import ListItemIcon from '@mui/material/ListItemIcon';
import ListItemText from '@mui/material/ListItemText';
import Menu from '@mui/material/Menu';
import MenuItem from '@mui/material/MenuItem';
import Popover from '@mui/material/Popover';
import Stack from '@mui/material/Stack';
import TextField from '@mui/material/TextField';
import Typography from '@mui/material/Typography';
// MUI Icons
import ArrowDownwardIcon from '@mui/icons-material/ArrowDownward';
import ArrowDropDownIcon from '@mui/icons-material/ArrowDropDown';
import ArrowUpwardIcon from '@mui/icons-material/ArrowUpward';
import ChevronRightIcon from '@mui/icons-material/ChevronRight';
import ExpandMoreIcon from '@mui/icons-material/ExpandMore';
import FilterAltIcon from '@mui/icons-material/FilterAlt';
// Custom
import { useFilter } from './FilterContext';
import { cellText, distinctValues, groupDates } from './excelFilter';
import { rowPasses } from './rowFilter';

const ExcelFilterContext = createContext({ rows: [], columnMap: new Map() });

export const ExcelFilterProvider = ({ rows, columnMap, children }) => {
  const value = useMemo(() => ({ rows: rows ?? [], columnMap }), [rows, columnMap]);
  return <ExcelFilterContext.Provider value={value}>{children}</ExcelFilterContext.Provider>;
};

// One line of the list: optional expand arrow, (tri-state) checkbox, label and count.
const ValueRow = ({ depth = 0, label, count, checked, indeterminate = false, onToggle, expanded, onExpand }) => (
  <ListItemButton dense onClick={onToggle} sx={{ pl: 1 + depth * 2 }}>
    {onExpand ? (
      <IconButton size="small" sx={{ p: 0, mr: 0.5 }} aria-label={expanded ? `Collapse ${label}` : `Expand ${label}`}
        onClick={(e) => { e.stopPropagation(); onExpand(); }}>
        {expanded ? <ExpandMoreIcon fontSize="small" /> : <ChevronRightIcon fontSize="small" />}
      </IconButton>
    ) : depth > 0 && <Box sx={{ width: 24, flexShrink: 0 }} />}
    <ListItemIcon sx={{ minWidth: 32 }}>
      <Checkbox edge="start" size="small" checked={checked} indeterminate={!checked && indeterminate} disableRipple />
    </ListItemIcon>
    <ListItemText primary={label} />
    <Typography variant="caption" color="text.secondary">{count}</Typography>
  </ListItemButton>
);

const ExcelFilterList = ({ column, current, values, onApply, onClose }) => {
  const [search, setSearch] = useState('');
  const [selected, setSelected] = useState(() => new Set(current ?? values.map((v) => v.value)));
  const visible = useMemo(
    () => (search ? values.filter((v) => v.value.toLowerCase().includes(search.toLowerCase())) : values),
    [values, search],
  );
  const allVisible = visible.length > 0 && visible.every((v) => selected.has(v.value));
  const someVisible = visible.some((v) => selected.has(v.value));

  const toggle = (value) => setSelected((prev) => {
    const next = new Set(prev);
    if (next.has(value)) next.delete(value); else next.add(value);
    return next;
  });
  // Ticks or unticks a group of values (all visible ones, a year or a month) together.
  const toggleGroup = (group) => setSelected((prev) => {
    const next = new Set(prev);
    const on = group.every((v) => prev.has(v.value));
    group.forEach((v) => (on ? next.delete(v.value) : next.add(v.value)));
    return next;
  });
  const toggleAll = () => toggleGroup(visible);

  // Dates list as Excel's tree (year, month, day) unless a search narrows them.
  const [expanded, setExpanded] = useState(() => new Set());
  const expand = (key) => setExpanded((prev) => {
    const next = new Set(prev);
    if (next.has(key)) next.delete(key); else next.add(key);
    return next;
  });
  const tree = column.type === 'date' && !search ? groupDates(values) : null;
  const groupRow = (key, label, group, count, depth) => {
    const on = group.every((v) => selected.has(v.value));
    return (
      <ValueRow key={key} depth={depth} label={label} count={count} checked={on}
        indeterminate={group.some((v) => selected.has(v.value))} onToggle={() => toggleGroup(group)}
        expanded={expanded.has(key)} onExpand={() => expand(key)} />
    );
  };
  const valueRow = (v, depth = 0) => (
    <ValueRow key={v.value} depth={depth} label={v.value} count={v.count} checked={selected.has(v.value)} onToggle={() => toggle(v.value)} />
  );

  // As in Excel, a search narrows the filter to the matching values that are ticked.
  const chosen = (search ? visible : values).map((v) => v.value).filter((v) => selected.has(v));
  const apply = () => onApply(chosen.length === values.length ? null : chosen);

  return (
    <Box sx={{ width: 280, p: 1.5 }}>
      <Typography variant="subtitle2" sx={{ mb: 1 }}>{typeof column.headerName === 'string' ? column.headerName : column.field}</Typography>
      <TextField size="small" fullWidth autoFocus placeholder="Search" value={search} onChange={(e) => setSearch(e.target.value)} />
      <List dense sx={{ maxHeight: 280, overflow: 'auto', mt: 1, border: 1, borderColor: 'divider', borderRadius: 1 }}>
        <ListItemButton dense onClick={toggleAll}>
          <ListItemIcon sx={{ minWidth: 32 }}>
            <Checkbox edge="start" size="small" checked={allVisible} indeterminate={!allVisible && someVisible} disableRipple />
          </ListItemIcon>
          <ListItemText primary={search ? '(Select all search results)' : '(Select all)'} />
        </ListItemButton>
        {tree ? [
          ...tree.years.flatMap((y) => {
            const yValues = y.months.flatMap((m) => m.values);
            const yKey = `${y.year}`;
            return [
              groupRow(yKey, yKey, yValues, y.count, 0),
              ...(expanded.has(yKey) ? y.months.flatMap((m) => {
                const mKey = `${y.year}-${m.month}`;
                return [
                  groupRow(mKey, m.label, m.values, m.count, 1),
                  ...(expanded.has(mKey) ? m.values.map((v) => valueRow(v, 2)) : []),
                ];
              }) : []),
            ];
          }),
          ...tree.blanks.map((v) => valueRow(v)),
        ] : visible.map((v) => valueRow(v))}
      </List>
      <Stack direction="row" spacing={1} sx={{ mt: 1, justifyContent: 'flex-end' }}>
        <Button size="small" onClick={() => onApply(null)} disabled={!current}>Clear</Button>
        <Button size="small" onClick={onClose}>Cancel</Button>
        <Button size="small" variant="contained" onClick={apply} disabled={chosen.length === 0}>OK</Button>
      </Stack>
    </Box>
  );
};

const ExcelHeader = ({ colDef }) => {
  const { rows, columnMap } = useContext(ExcelFilterContext);
  const { filterModel, updateFilter } = useFilter();
  const [anchor, setAnchor] = useState(null);
  const column = columnMap.get(colDef.field) ?? colDef;
  const sort = useGridSelector(useGridApiContext(), gridSortModelSelector).find((m) => m.field === colDef.field)?.sort;
  const SortIcon = sort === 'asc' ? ArrowUpwardIcon : ArrowDownwardIcon;

  const current = filterModel.items.find((i) => i.field === colDef.field && i.operator === 'in')?.value ?? null;
  const values = useMemo(() => {
    if (!anchor) return [];
    const others = filterModel.items.filter((i) => !(i.field === colDef.field && i.operator === 'in'));
    return distinctValues(column, rows.filter((r) => rowPasses(r, others, columnMap)));
  }, [anchor, filterModel, rows, columnMap, column, colDef.field]);

  const open = (e) => { e.stopPropagation(); setAnchor(e.currentTarget); };
  const close = () => setAnchor(null);

  return (
    <Box sx={{ position: 'relative', display: 'flex', alignItems: 'center', minWidth: 0, width: '100%', justifyContent: 'center' }}>
      {/* The grid's own sort arrow takes too much room in narrow columns, so it is drawn here, over the left edge. */}
      {sort && <SortIcon sx={{ fontSize: 12, position: 'absolute', left: 0 }} color="primary" aria-label={`Sorted ${sort === 'asc' ? 'ascending' : 'descending'}`} />}
      <Box sx={{ overflow: 'hidden', textOverflow: 'ellipsis', fontWeight: 600 }}>{colDef.headerName}</Box>
      {/* Over the header's right edge, so narrow columns keep their title; shown on hover or when on. */}
      <IconButton
        size="small" onClick={open}
        sx={{
          p: 0, position: 'absolute', right: 0, bgcolor: 'background.paper',
          opacity: current || anchor ? 1 : 0, '.MuiDataGrid-columnHeader:hover &, &:focus-visible': { opacity: 1 },
        }}
        color={current ? 'primary' : 'default'}
        aria-label={`Filter ${typeof colDef.headerName === 'string' ? colDef.headerName : colDef.field}`}
      >
        {current ? <FilterAltIcon sx={{ fontSize: 14 }} /> : <ArrowDropDownIcon sx={{ fontSize: 16 }} />}
      </IconButton>
      <Popover
        open={!!anchor} anchorEl={anchor} onClose={close} onClick={(e) => e.stopPropagation()}
        anchorOrigin={{ vertical: 'bottom', horizontal: 'left' }}
      >
        {anchor && (
          <ExcelFilterList
            column={column} current={current} values={values} onClose={close}
            onApply={(value) => { updateFilter(colDef.field, 'in', value); close(); }}
          />
        )}
      </Popover>
    </Box>
  );
};

/**
 * Right-click on a cell: a menu to keep only the rows with that cell's value (the same filter as
 * ticking just that value in the column's list).
 */
// eslint-disable-next-line react-refresh/only-export-components
export const useCellFilterMenu = (apiRef, columnMap) => {
  const { updateFilter } = useFilter();
  const [menu, setMenu] = useState(null);

  const onContextMenu = (e) => {
    if (e.shiftKey) return; // Shift+right-click keeps the browser's menu (copy)
    const field = e.currentTarget.getAttribute('data-field');
    const id = e.currentTarget.closest('[data-id]')?.getAttribute('data-id');
    const column = columnMap.get(field);
    const row = id == null ? null : apiRef.current?.getRow(id);
    if (!column || !row || column.filterable === false) return;
    e.preventDefault();
    const name = typeof column.headerName === 'string' && column.headerName ? column.headerName : field;
    setMenu({ x: e.clientX, y: e.clientY, field, name, value: cellText(column, row) });
  };

  const close = () => setMenu(null);
  const element = (
    <Menu open={!!menu} onClose={close} anchorReference="anchorPosition"
      anchorPosition={menu ? { top: menu.y, left: menu.x } : undefined}>
      {menu && <MenuItem onClick={() => { updateFilter(menu.field, 'in', [menu.value]); close(); }}>
        <ListItemIcon><FilterAltIcon fontSize="small" /></ListItemIcon>
        <ListItemText primary={`Filter by "${menu.value}"`} secondary={menu.name} />
      </MenuItem>}
    </Menu>
  );
  return { onContextMenu, element };
};

/** The columns with the Excel-style filter button in their headers. */
// eslint-disable-next-line react-refresh/only-export-components
export const withExcelHeaders = (columns) => columns.map((c) => ({
  ...c,
  headerClassName: [c.headerClassName, 'excel-header'].filter(Boolean).join(' '),
  renderHeader: (params) => <ExcelHeader colDef={params.colDef} />,
}));
