// Fork addition: the flight's times that don't add up, shown while it is being edited.
import { useMemo } from 'react';
// MUI
import Alert from '@mui/material/Alert';
import AlertTitle from '@mui/material/AlertTitle';
// Custom
import { checkFlight } from '../../util/flightChecks';
import { formatTimeField } from '../../util/helpers';
import useSettings from '../../hooks/useSettings';

// eslint-disable-next-line react-refresh/only-export-components
export const useFlightChecks = (flight) => {
  const { timeFieldsFormat } = useSettings();
  return useMemo(() => checkFlight(flight, (m) => formatTimeField(m, timeFieldsFormat, true)), [flight, timeFieldsFormat]);
};

export const FlightChecks = ({ flight }) => {
  const issues = useFlightChecks(flight);
  if (issues.length === 0) return null;
  return (
    <Alert severity="warning" sx={{ mb: 1 }}>
      <AlertTitle>Times don't add up</AlertTitle>
      {issues.map((i) => <div key={i.code}>{i.message}</div>)}
    </Alert>
  );
};

export default FlightChecks;
