import { describe, expect, it } from 'vitest';
import { BLANK, compareMinutes, distinctValues, groupDates } from './excelFilter';

const dateCol = { field: 'date', type: 'date', valueGetter: (v) => (v ? new Date(`${v}T00:00:00`) : null), valueFormatter: (v) => (v ? v.toISOString().slice(0, 10) : '') };
const rows = [{ date: '2024-03-15' }, { date: '2024-03-01' }, { date: '2024-03-01' }, { date: '2026-01-10' }, { date: '' }];

describe('excelFilter', () => {
  it('lists distinct values with counts, dates in order and blanks last', () => {
    expect(distinctValues(dateCol, rows).map((v) => [v.value, v.count]))
      .toEqual([['2024-03-01', 2], ['2024-03-15', 1], ['2026-01-10', 1], [BLANK, 1]]);
  });

  it('groups dates by year and month, blanks apart', () => {
    const { years, blanks } = groupDates(distinctValues(dateCol, rows));
    expect(years.map((y) => [y.year, y.count])).toEqual([[2024, 3], [2026, 1]]);
    expect(years[0].months.map((m) => [m.label, m.values.length])).toEqual([['March', 2]]);
    expect(blanks.map((v) => v.value)).toEqual([BLANK]);
  });

  it('sorts times as minutes, text or numbers', () => {
    expect(['90', 30, '', '600'].sort(compareMinutes)).toEqual(['', 30, '90', '600']);
  });
});
