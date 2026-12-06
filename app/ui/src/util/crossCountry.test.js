import { describe, expect, it } from 'vitest';
import { crossCountryOf } from './crossCountry';

describe('crossCountryOf', () => {
  it.each([
    ['away', 'LPPT', 'LPFR', 90, 90],
    ['local', 'LPCS', 'LPCS', 90, 0],
    ['arrival not entered yet', 'LPPT', '', 60, 0],
    ['no total yet', 'LPPT', 'LPFR', 0, 0],
  ])('%s', (_name, dep, arr, total, want) => {
    expect(crossCountryOf(dep, arr, total)).toBe(want);
  });
});
