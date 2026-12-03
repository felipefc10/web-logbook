import { describe, expect, it } from 'vitest';
import { mergeColumnOrder } from './columnOrder';

// The same cases are in the Android app's ColumnsTest.kt.
const all = ['date', 'remarks', 'tags', 'custom_fields.x'];

describe('mergeColumnOrder', () => {
  it('keeps the saved order, drops hidden and unknown, slots the rest after their default neighbour', () => {
    expect(mergeColumnOrder(all, ['remarks', 'gone', 'date'], ['tags'])).toEqual(['remarks', 'custom_fields.x', 'date']);
  });
  it('uses the default order without a saved layout', () => {
    expect(mergeColumnOrder(all)).toEqual(all);
  });
  it('puts a new column after the one before it by default', () => {
    expect(mergeColumnOrder(['date', 'total', 'xc', 'pic'], ['pic', 'date', 'total'])).toEqual(['pic', 'date', 'total', 'xc']);
    expect(mergeColumnOrder(['a', 'b', 'x', 'y'], ['b', 'a'])).toEqual(['b', 'x', 'y', 'a']);
  });
  it('puts a new first column first', () => {
    expect(mergeColumnOrder(['n', 'a', 'b'], ['b', 'a'])).toEqual(['n', 'b', 'a']);
  });
});
