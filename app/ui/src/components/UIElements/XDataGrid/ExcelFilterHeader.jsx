// Fork addition: Excel-style filter on every column header. The button opens a list of the
// column's values (only those of the rows the other filters keep), with a search box and
// "Select all"; OK keeps the rows whose value is ticked.
import { createContext, useContext, useMemo, useState } from 'react';
// MUI
import Box from '@mui/material/Box';
import Button from '@mui/material/Button';
import Checkbox from '@mui/material/Checkbox';
import IconButton from '@mui/material/IconButton';
import List from '@mui/material/List';
import ListItemButton from '@mui/material/ListItemButton';
import ListItemIcon from '@mui/material/ListItemIcon';
import ListItemText from '@mui/material/ListItemText';
import Popover from '@mui/material/Popover';
import Stack from '@mui/material/Stack';
import TextField from '@mui/material/TextField';
import Typography from '@mui/material/Typography';
// MUI Icons
import ArrowDropDownIcon from '@mui/icons-material/ArrowDropDown';
import FilterAltIcon from '@mui/icons-material/FilterAlt';
// Custom
import { useFilter } from './FilterContext';
import { distinctValues } from './excelFilter';
import { rowPasses } from './rowFilter';

const ExcelFilterContext = createContext({ rows: [], columnMap: new Map() });

export const ExcelFilterProvider = ({ rows, columnMap, children }) => {
  const value = useMemo(() => ({ rows: rows ?? [], columnMap }), [rows, columnMap]);
  return <ExcelFilterContext.Provider value={value}>{children}</ExcelFilterContext.Provider>;
};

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
  const toggleAll = () => setSelected((prev) => {
    const next = new Set(prev);
    visible.forEach((v) => (allVisible ? next.delete(v.value) : next.add(v.value)));
    return next;
  });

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
        {visible.map((v) => (
          <ListItemButton key={v.value} dense onClick={() => toggle(v.value)}>
            <ListItemIcon sx={{ minWidth: 32 }}>
              <Checkbox edge="start" size="small" checked={selected.has(v.value)} disableRipple />
            </ListItemIcon>
            <ListItemText primary={v.value} />
            <Typography variant="caption" color="text.secondary">{v.count}</Typography>
          </ListItemButton>
        ))}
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

/** The columns with the Excel-style filter button in their headers. */
// eslint-disable-next-line react-refresh/only-export-components
export const withExcelHeaders = (columns) => columns.map((c) => ({
  ...c,
  renderHeader: (params) => <ExcelHeader colDef={params.colDef} />,
}));
