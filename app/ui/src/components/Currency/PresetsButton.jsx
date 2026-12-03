import { useCallback, useState } from 'react';
import { useMutation, useQuery } from '@tanstack/react-query';
// MUI UI elements
import Button from '@mui/material/Button';
import Checkbox from '@mui/material/Checkbox';
import Dialog from '@mui/material/Dialog';
import DialogActions from '@mui/material/DialogActions';
import DialogContent from '@mui/material/DialogContent';
import DialogTitle from '@mui/material/DialogTitle';
import FormControlLabel from '@mui/material/FormControlLabel';
import IconButton from '@mui/material/IconButton';
import LinearProgress from '@mui/material/LinearProgress';
import Tooltip from '@mui/material/Tooltip';
import Typography from '@mui/material/Typography';
// MUI Icons
import PlaylistAddOutlinedIcon from '@mui/icons-material/PlaylistAddOutlined';
// Custom
import { addCurrencyPresets, fetchCurrencyPresets } from '../../util/http/currency';
import { queryClient } from '../../util/http/http';
import { useErrorNotification } from '../../hooks/useAppNotifications';
import { useDialogs } from '../../hooks/useDialogs/useDialogs';

// Fork: adds the EASA Part-FCL aeroplane rules the server offers in one go.
const PresetsDialog = ({ open, onClose }) => {
  const { data: presets, isLoading, isError, error } = useQuery({
    queryKey: ['currency-presets'],
    queryFn: ({ signal }) => fetchCurrencyPresets({ signal }),
    gcTime: 0,
  });
  useErrorNotification({ isError, error, fallbackMessage: 'Failed to load currency presets' });
  const [picked, setPicked] = useState(null); // null until the user changes something: the defaults
  const chosen = picked ?? new Set((presets ?? []).filter(p => p.default && !p.added).map(p => p.id));

  const { mutateAsync, isPending, isError: isAddError, error: addError } = useMutation({
    mutationFn: () => addCurrencyPresets({ ids: [...chosen] }),
    onSuccess: async () => { await queryClient.invalidateQueries({ queryKey: ['currency'] }) },
  });
  useErrorNotification({ isError: isAddError, error: addError, fallbackMessage: 'Failed to add currency presets' });

  const toggle = (id) => {
    const next = new Set(chosen);
    if (next.has(id)) next.delete(id); else next.add(id);
    setPicked(next);
  };
  const handleAdd = useCallback(async () => { await mutateAsync(); onClose() }, [mutateAsync, onClose]);

  return (
    <Dialog fullWidth open={open} onClose={() => onClose()}>
      <DialogTitle>EASA currency (aeroplanes)</DialogTitle>
      <DialogContent>
        {isLoading && <LinearProgress />}
        {(presets ?? []).map(p => (
          <FormControlLabel key={p.id} sx={{ alignItems: 'flex-start', display: 'flex', mb: 1 }}
            control={<Checkbox sx={{ pt: 0.5 }} disabled={p.added} checked={p.added || chosen.has(p.id)} onChange={() => toggle(p.id)} />}
            label={<>
              <Typography variant="body2" fontWeight="bold">{p.rule.name}{p.added && ' (already added)'}</Typography>
              <Typography variant="caption" color="text.secondary">{p.description}</Typography>
            </>}
          />
        ))}
        <Typography variant="caption" color="text.secondary" component="p" sx={{ mt: 1 }}>
          Rating expiry dates (SEP 24 months, MEP and IR 12 months), proficiency checks and the medical are dates, not flight experience: keep them on the Licensing page.
        </Typography>
      </DialogContent>
      <DialogActions>
        <Button onClick={() => onClose()}>Cancel</Button>
        <Button variant="contained" disabled={chosen.size === 0 || isPending} onClick={handleAdd}>
          Add {chosen.size || ''}
        </Button>
      </DialogActions>
    </Dialog>
  );
};

export const PresetsButton = () => {
  const dialogs = useDialogs();
  const handleClick = useCallback(async () => { await dialogs.open(PresetsDialog) }, [dialogs]);

  return (
    <Tooltip title="Add EASA currency presets">
      <IconButton onClick={handleClick}><PlaylistAddOutlinedIcon /></IconButton>
    </Tooltip>
  );
};

export default PresetsButton;
