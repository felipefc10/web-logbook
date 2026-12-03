// Fork addition: times of a flight record that should add up but don't. The Android app has the
// same rules in FlightChecks.kt; keep both in step (their tests share the same cases).
//
// Rules, with every time in minutes:
//   - single pilot (SE + ME) equals the total, or multi-pilot time equals it when there is some
//   - PIC + co-pilot + dual + instructor equals the total; PIC + co-pilot + dual is accepted too
//     when instructor time is logged, since instructor time is also PIC time
//   - night and IFR are not more than the total
//   - the total matches the block time from the departure and arrival times, when both are set
// A flight with no total time (an FSTD session) is only checked for night and IFR.

const hhmm = (t) => {
  if (!/^\d{4}$/.test(t ?? '')) return null;
  const h = Number(t.slice(0, 2));
  const m = Number(t.slice(2));
  return h < 24 && m < 60 ? h * 60 + m : null;
};

export const blockMinutes = (departure, arrival) => {
  const d = hhmm(departure);
  const a = hhmm(arrival);
  if (d === null || a === null) return null;
  return (a - d + 1440) % 1440;
};

/**
 * @param flight a flight record as the API returns it
 * @param fmt formats minutes for the messages, e.g. (m) => formatTimeField(m, 1, true)
 * @returns a list of { code, message }, empty when everything adds up
 */
export const checkFlight = (flight, fmt = (m) => `${m} min`) => {
  const t = flight?.time ?? {};
  const v = (k) => Number(t[k]) || 0;
  const total = v('total_time');
  const issues = [];
  const add = (code, message) => issues.push({ code, message });

  if (v('night_time') > total) add('night', `Night ${fmt(v('night_time'))} is more than the total ${fmt(total)}`);
  if (v('ifr_time') > total) add('ifr', `IFR ${fmt(v('ifr_time'))} is more than the total ${fmt(total)}`);
  if (total === 0) return issues;

  if (v('mcc_time') > 0) {
    if (v('mcc_time') !== total) add('pilots', `Multi-pilot ${fmt(v('mcc_time'))} is not the total ${fmt(total)}`);
  } else {
    const sp = v('se_time') + v('me_time');
    if (sp !== total) add('pilots', `SE + ME ${fmt(sp)} is not the total ${fmt(total)}`);
  }

  const fn = v('pic_time') + v('co_pilot_time') + v('dual_time');
  const instr = v('instructor_time');
  if (fn + instr !== total && !(instr > 0 && fn === total)) {
    add('function', `PIC + Co-pilot + Dual + Instructor ${fmt(fn + instr)} is not the total ${fmt(total)}`);
  }

  const block = blockMinutes(flight?.departure?.time, flight?.arrival?.time);
  if (block !== null && block !== total) {
    add('block', `Total ${fmt(total)} is not the block time ${fmt(block)} from the departure and arrival times`);
  }
  return issues;
};

/** The flights with issues, newest first as given: [{ flight, issues }]. */
export const checkLogbook = (flights, fmt) =>
  (flights ?? [])
    .map((flight) => ({ flight, issues: checkFlight(flight, fmt) }))
    .filter((r) => r.issues.length > 0);
