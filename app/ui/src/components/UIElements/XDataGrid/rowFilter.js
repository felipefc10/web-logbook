import dayjs from 'dayjs';
import isSameOrAfter from 'dayjs/plugin/isSameOrAfter';
import isSameOrBefore from 'dayjs/plugin/isSameOrBefore';
import { isExcelFilter, passesExcelFilter } from './excelFilter';

dayjs.extend(isSameOrAfter);
dayjs.extend(isSameOrBefore);

// rowPasses tells whether a row passes every filter item (the filter panel's and the Excel-style ones).
export const rowPasses = (row, items, columnMap) => items.every((filter) => {
  const { field, operator, value } = filter;
  const column = columnMap.get(field);
  if (isExcelFilter(filter)) return passesExcelFilter(filter, column, row);
  if (!column) return true;

  const rowValue = column.valueGetter ? column.valueGetter(row[field], row) : row[field];
  const type = column.columnType || column.type;

  const hasRowValue = rowValue !== null && rowValue !== undefined && rowValue !== '';

  if (operator === 'contains') {
    return String(rowValue || '').toLowerCase().includes(String(value).toLowerCase());
  }

  if (operator === 'equals') {
    if (type === 'boolean') {
      return !!rowValue === !!value;
    }
    if (type === 'autocomplete') {
      const tags = rowValue.split(',').map((item) => item.trim()).filter(Boolean);
      const selectedTags = Array.isArray(value) ? value : value.split(',').map((item) => item.trim()).filter(Boolean);
      return selectedTags.every((tag) => tags.includes(tag));
    }
    return rowValue === value;
  }

  if (operator === '>=' || operator === '<=') {
    if (!hasRowValue) return false;

    if (type === 'date') {
      const v = dayjs(value);
      const rv = dayjs(rowValue);
      return operator === '>=' ? rv.isSameOrAfter(v, 'day') : rv.isSameOrBefore(v, 'day');
    }

    if (type === 'number' || type === 'time') {
      const v = Number(value);
      const rv = Number(rowValue);
      return operator === '>=' ? rv >= v : rv <= v;
    }
  }

  return true;
});
