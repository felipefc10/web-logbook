// Fork addition: the logbook's visible columns from a saved layout. The saved order comes first;
// a column it does not list (one added later, like XC) and that is not hidden goes right after the
// column before it in the default order, instead of at the far end.
export const mergeColumnOrder = (defaultFields, savedOrder = [], hidden = []) => {
  const known = new Set(defaultFields);
  const hide = new Set(hidden);
  const result = [...new Set(savedOrder)].filter((f) => known.has(f) && !hide.has(f));
  const placed = new Set(result);
  defaultFields.forEach((field, i) => {
    if (placed.has(field) || hide.has(field)) return;
    let anchor = -1;
    for (let j = i - 1; j >= 0 && anchor < 0; j -= 1) anchor = result.indexOf(defaultFields[j]);
    result.splice(anchor + 1, 0, field);
    placed.add(field);
  });
  return result;
};
