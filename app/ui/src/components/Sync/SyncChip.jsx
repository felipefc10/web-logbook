// Cloud sync (fork addition): the toolbar chip, always visible like the version chip.
import { useNavigate } from 'react-router-dom';
// MUI
import Chip from '@mui/material/Chip';
// Custom
import { syncState, useSyncStatus } from '../../hooks/queries/useSyncStatusQuery';

export const SyncChip = () => {
  const navigate = useNavigate();
  const { data } = useSyncStatus();
  if (!data?.enabled) return null;

  const { label, color, Icon } = syncState(data);
  return (
    <Chip size="small" variant="outlined" color={color} icon={<Icon />} label={label}
      onClick={() => navigate('/settings')} sx={{ mr: 1 }} />
  );
};

export default SyncChip;
