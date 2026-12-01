// Cloud sync (fork addition): status query and its chip state, shared by the chip and the Sync page.
import { useQuery } from '@tanstack/react-query';
// MUI Icons
import CloudDoneOutlinedIcon from '@mui/icons-material/CloudDoneOutlined';
import CloudOffOutlinedIcon from '@mui/icons-material/CloudOffOutlined';
import CloudUploadOutlinedIcon from '@mui/icons-material/CloudUploadOutlined';
import WarningAmberOutlinedIcon from '@mui/icons-material/WarningAmberOutlined';
// Custom
import { fetchSyncStatus } from '../../util/http/sync';

export const useSyncStatus = () => useQuery({
  queryKey: ['sync-status'],
  queryFn: ({ signal }) => fetchSyncStatus({ signal }),
  refetchInterval: 15000,
});

// syncState turns the status into the chip's label, colour and icon.
export const syncState = (s) => {
  if (!s?.signed_in) return { label: 'Sign in', color: 'default', Icon: CloudOffOutlinedIcon };
  if (s.conflicts > 0) return { label: `${s.conflicts} conflict${s.conflicts > 1 ? 's' : ''}`, color: 'error', Icon: WarningAmberOutlinedIcon };
  if (s.last_error) return { label: s.pending > 0 ? `${s.pending} offline` : 'Offline', color: 'warning', Icon: CloudOffOutlinedIcon };
  if (s.pending > 0) return { label: `${s.pending} pending`, color: 'info', Icon: CloudUploadOutlinedIcon };
  return { label: 'Synced', color: 'success', Icon: CloudDoneOutlinedIcon };
};

