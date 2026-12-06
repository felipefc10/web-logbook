// Fork: the cross-country time a new flight gets, as models.CrossCountryOf on the server: the whole
// flight when it lands away from its departure. A round trip that was cross-country gets its time by
// hand. Nothing until both places are entered.
export const crossCountryOf = (dep, arr, total) => (dep && arr && total && dep !== arr ? total : 0);
