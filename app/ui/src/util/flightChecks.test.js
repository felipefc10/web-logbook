import { describe, expect, it } from 'vitest';
import { blockMinutes, checkFlight, checkLogbook } from './flightChecks';

// The same cases are in the Android app's FlightChecksTest.kt.
const flight = (time, dep = '', arr = '') => ({ time, departure: { time: dep }, arrival: { time: arr } });
const codes = (f) => checkFlight(f).map((i) => i.code);

describe('checkFlight', () => {
  it('accepts a complete single-engine flight', () => {
    expect(codes(flight({ total_time: 70, se_time: 70, pic_time: 70, night_time: 0 }, '1130', '1240'))).toEqual([]);
  });
  it('flags a missing single-pilot time', () => {
    expect(codes(flight({ total_time: 70, pic_time: 70 }))).toEqual(['pilots']);
  });
  it('flags a missing function time', () => {
    expect(codes(flight({ total_time: 70, se_time: 70 }))).toEqual(['function']);
  });
  it('accepts multi-pilot time equal to the total, with ME also logged', () => {
    expect(codes(flight({ total_time: 120, me_time: 120, mcc_time: 120, co_pilot_time: 120 }))).toEqual([]);
  });
  it('flags multi-pilot time that is not the total', () => {
    expect(codes(flight({ total_time: 120, mcc_time: 100, co_pilot_time: 120 }))).toEqual(['pilots']);
  });
  it('accepts instructor time logged on top of PIC time', () => {
    expect(codes(flight({ total_time: 60, se_time: 60, pic_time: 60, instructor_time: 60 }))).toEqual([]);
  });
  it('accepts instructor time logged instead of PIC time', () => {
    expect(codes(flight({ total_time: 60, se_time: 60, instructor_time: 60 }))).toEqual([]);
  });
  it('flags night and IFR above the total', () => {
    expect(codes(flight({ total_time: 60, se_time: 60, pic_time: 60, night_time: 61, ifr_time: 90 }))).toEqual(['night', 'ifr']);
  });
  it('flags a total that is not the block time, across midnight too', () => {
    expect(codes(flight({ total_time: 60, se_time: 60, pic_time: 60 }, '2330', '0040'))).toEqual(['block']);
    expect(codes(flight({ total_time: 70, se_time: 70, pic_time: 70 }, '2330', '0040'))).toEqual([]);
  });
  it('only checks night and IFR on an FSTD session', () => {
    expect(codes(flight({ total_time: 0, night_time: 0 }, '1000', '1200'))).toEqual([]);
  });
  it('writes the times with the given format', () => {
    const [issue] = checkFlight(flight({ total_time: 90, pic_time: 90 }), (m) => `${m / 60}h`);
    expect(issue.message).toBe('SE + ME 0h is not the total 1.5h');
  });
});

describe('blockMinutes', () => {
  it('reads HHMM times and ignores anything else', () => {
    expect(blockMinutes('1000', '1130')).toBe(90);
    expect(blockMinutes('10:00', '1130')).toBe(null);
    expect(blockMinutes('', '1130')).toBe(null);
    expect(blockMinutes('2500', '1130')).toBe(null);
  });
});

describe('checkLogbook', () => {
  it('lists only the flights with issues', () => {
    const ok = flight({ total_time: 60, se_time: 60, pic_time: 60 });
    const bad = flight({ total_time: 60, pic_time: 60 });
    expect(checkLogbook([ok, bad, ok]).map((r) => r.flight)).toEqual([bad]);
  });
});
