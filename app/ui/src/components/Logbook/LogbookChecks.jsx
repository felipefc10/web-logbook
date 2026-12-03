// Fork addition: warns when flights have times that don't add up (util/flightChecks.js), lists
// them, and can filter the table to just those flights.
import { useMemo, useState } from 'react';
import { Link } from 'react-router';
// MUI
import Alert from '@mui/material/Alert';
import Box from '@mui/material/Box';
import Button from '@mui/material/Button';
import Collapse from '@mui/material/Collapse';
import Typography from '@mui/material/Typography';
// Custom
import { checkLogbook } from '../../util/flightChecks';
import { formatTimeField } from '../../util/helpers';
import useSettings from '../../hooks/useSettings';
import { useFilter } from '../UIElements/XDataGrid/FilterContext';

export const LogbookChecks = ({ data }) => {
  const { timeFieldsFormat, dateFieldsFormat } = useSettings();
  const { filterModel, updateFilter } = useFilter();
  const [open, setOpen] = useState(false);

  const problems = useMemo(
    () => checkLogbook(data, (m) => formatTimeField(m, timeFieldsFormat, true)),
    [data, timeFieldsFormat],
  );
  const onlyThese = filterModel.items.some((i) => i.operator === 'uuids');
  // Stays while "Show only these" is on, so the list can be put back even once every flight is fixed.
  if (problems.length === 0 && !onlyThese) return null;
  const toggleOnlyThese = () => updateFilter('uuid', 'uuids', onlyThese ? null : problems.map((p) => p.flight.uuid));
  const date = (d) => {
    const [y, m, day] = (d ?? '').split('-');
    return (dateFieldsFormat || 'DD/MM/YYYY').replace('YYYY', y).replace('MM', m).replace('DD', day);
  };

  return (
    <Alert
      severity="warning" sx={{ mb: 1 }}
      action={
        <Box sx={{ display: 'flex', gap: 1 }}>
          {problems.length > 0 && <Button color="inherit" size="small" onClick={() => setOpen(!open)}>{open ? 'Hide' : 'Details'}</Button>}
          <Button color="inherit" size="small" onClick={toggleOnlyThese}>{onlyThese ? 'Show all' : 'Show only these'}</Button>
        </Box>
      }
    >
      {problems.length === 0 ? "Every flight's times add up."
        : `${problems.length === 1 ? '1 flight has' : `${problems.length} flights have`} times that don't add up.`}
      <Collapse in={open}>
        <Box sx={{ mt: 1, maxHeight: 300, overflow: 'auto' }}>
          {problems.map(({ flight, issues }) => (
            <Box key={flight.uuid} sx={{ mb: 1 }}>
              <Typography variant="body2" component={Link} to={`/logbook/${flight.uuid}`} sx={{ fontWeight: 600, color: 'inherit' }}>
                {date(flight.date)} {flight.departure?.place}-{flight.arrival?.place} {flight.aircraft?.reg_name}
              </Typography>
              {issues.map((i) => <Typography key={i.code} variant="body2">{i.message}</Typography>)}
            </Box>
          ))}
        </Box>
      </Collapse>
    </Alert>
  );
};

export default LogbookChecks;
