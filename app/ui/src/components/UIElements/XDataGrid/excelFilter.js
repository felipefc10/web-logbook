// Fork addition: Excel-style column filters. A filter item { field, operator: 'in', value: [...] }
// keeps the rows whose cell, as shown in the table, is one of the chosen values. The list a column
// offers holds the values of the rows that every other filter keeps, as in Excel.
import dayjs from 'dayjs';

export const BLANK = '(Blanks)';

const rawValue = (column, row) => (column.valueGetter ? column.valueGetter(row[column.field], row) : row[column.field]);

/** The cell as the table shows it, or BLANK. */
export const cellText = (column, row) => {
  const raw = rawValue(column, row);
  let text;
  if (column.type === 'boolean') {
    text = raw ? 'Yes' : 'No';
  } else if (column.valueFormatter) {
    text = column.valueFormatter(raw, row);
  } else if (column.type === 'date' && raw) {
    text = dayjs(raw).format('YYYY-MM-DD');
  } else {
    text = raw;
  }
  text = text === null || text === undefined ? '' : String(text).trim();
  return text === '' ? BLANK : text;
};

/** The sort key of a cell, so dates, times and numbers sort as such. */
const sortKey = (column, row) => {
  const raw = rawValue(column, row);
  if (raw instanceof Date) return raw.getTime();
  if (typeof raw === 'number') return raw;
  return null;
};

/** The distinct values of a column over the given rows, with how many rows hold each. */
export const distinctValues = (column, rows) => {
  const map = new Map();
  for (const row of rows) {
    const text = cellText(column, row);
    const entry = map.get(text);
    if (entry) entry.count += 1;
    else map.set(text, { value: text, count: 1, key: sortKey(column, row) });
  }
  return [...map.values()].sort((a, b) => {
    if (a.value === BLANK) return 1;
    if (b.value === BLANK) return -1;
    if (a.key !== null && b.key !== null) return a.key - b.key;
    return a.value.localeCompare(b.value, undefined, { numeric: true, sensitivity: 'base' });
  });
};

export const isExcelFilter = (item) => item.operator === 'in' || item.operator === 'uuids';

/** Whether the row passes an 'in' item ('uuids' keeps the rows whose uuid is listed). */
export const passesExcelFilter = (item, column, row) => {
  if (item.operator === 'uuids') return item.value.includes(row.uuid);
  if (!column) return true;
  return item.value.includes(cellText(column, row));
};
