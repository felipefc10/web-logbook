// Fork: the cross-country time a new flight gets, as models.CrossCountryOf on the server: the whole
// flight when it lands away from its departure or is tagged "XC" (a round trip with a landing
// elsewhere). Nothing until both places are entered.
export const crossCountryOf = (dep, arr, tags, total) => {
  if (!dep || !arr || !total) return 0;
  if (dep !== arr) return total;
  const tagged = String(tags ?? "").split(",").some((t) => t.trim().toUpperCase() === "XC");
  return tagged ? total : 0;
};
