// Cloud sync (fork addition): account, status and conflicts, at the top of the Settings page (and the Android app's).
import { useState } from 'react';
import { useMutation, useQuery } from '@tanstack/react-query';
// MUI
import Box from '@mui/material/Box';
import Button from '@mui/material/Button';
import Card from '@mui/material/Card';
import CardContent from '@mui/material/CardContent';
import Dialog from '@mui/material/Dialog';
import DialogActions from '@mui/material/DialogActions';
import DialogContent from '@mui/material/DialogContent';
import DialogTitle from '@mui/material/DialogTitle';
import Grid from '@mui/material/Grid';
import Link from '@mui/material/Link';
import Stack from '@mui/material/Stack';
import Table from '@mui/material/Table';
import TableBody from '@mui/material/TableBody';
import TableCell from '@mui/material/TableCell';
import TableHead from '@mui/material/TableHead';
import TableRow from '@mui/material/TableRow';
import Typography from '@mui/material/Typography';
// Custom
import CardHeader from '../UIElements/CardHeader';
import { useSyncStatus } from '../../hooks/queries/useSyncStatusQuery';
import { fetchSyncConflicts, resolveConflict, startDeviceSignIn, syncNow, syncSignOut } from '../../util/http/sync';
import { useErrorNotification, useSuccessNotification } from '../../hooks/useAppNotifications';
import { queryClient } from '../../util/http/http';

const when = (ms) => (ms > 1 ? new Date(ms).toLocaleString() : '');

const age = (ms) => {
  if (!ms) return 'never';
  const s = Math.round((Date.now() - ms) / 1000);
  if (s < 60) return 'just now';
  if (s < 3600) return `${Math.round(s / 60)} min ago`;
  if (s < 86400) return `${Math.round(s / 3600)} h ago`;
  return new Date(ms).toLocaleString();
};

const describe = (c) => {
  const r = c.winner || c.loser || {};
  switch (c.table) {
    case 'logbook': return `Flight ${r.date ?? ''} ${r.departure_place ?? ''}-${r.arrival_place ?? ''}`;
    case 'settings2': return 'Settings';
    case 'aircrafts': return `Aircraft ${c.key}`;
    default: return `${c.table} ${c.key}`;
  }
};

const show = (v) => {
  if (v === null || v === undefined) return '';
  if (typeof v === 'object') return JSON.stringify(v);
  return String(v);
};

// Queries that a sync cannot change; everything else is refetched after a sync
// action, since a sync or a resolved conflict can change any page.
const NOT_SYNCED = new Set(['version', 'latestRelease', 'auth-enabled']);

// useAction wraps a sync request with notifications and that refresh.
const useAction = (fn, okMessage, errorMessage) => {
  const m = useMutation({
    mutationFn: fn,
    onSettled: () => queryClient.invalidateQueries({ predicate: (q) => !NOT_SYNCED.has(q.queryKey[0]) }),
  });
  useErrorNotification({ isError: m.isError, error: m.error, fallbackMessage: errorMessage });
  useSuccessNotification({ isSuccess: m.isSuccess && !!okMessage, message: okMessage });
  return m;
};

const ConflictCard = ({ c }) => {
  const resolve = useAction(resolveConflict, 'Conflict resolved', 'Cannot resolve conflict');
  const w = c.winner || {};
  const l = c.loser || {};
  const differs = [...new Set([...Object.keys(w), ...Object.keys(l)])].filter((k) => show(w[k]) !== show(l[k]));

  return (
    <Card variant="outlined" sx={{ mb: 1 }}>
      <CardContent>
        <CardHeader title={describe(c)} />
        <Typography variant="body2" sx={{ mb: 1 }}>
          Both {c.winner_device} and {c.loser_device} changed this before they synced.
          The newer one ({c.winner_device}) is in the logbook now.
        </Typography>
        {(!c.winner || !c.loser) && (
          <Typography variant="body2" color="error">{!c.winner ? c.winner_device : c.loser_device}: deleted</Typography>
        )}
        <Box sx={{ overflowX: 'auto' }}>
          <Table size="small">
            <TableHead>
              <TableRow>
                <TableCell>Field</TableCell>
                <TableCell>{c.winner_device} {when(c.winner_changed)}</TableCell>
                <TableCell>{c.loser_device} {when(c.loser_changed)}</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {differs.map((k) => (
                <TableRow key={k}>
                  <TableCell>{k}</TableCell>
                  <TableCell sx={{ wordBreak: 'break-word' }}>{show(w[k])}</TableCell>
                  <TableCell sx={{ wordBreak: 'break-word' }}>{show(l[k])}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </Box>
        <Stack direction="row" spacing={1} sx={{ mt: 1 }}>
          <Button variant="contained" disabled={resolve.isPending} onClick={() => resolve.mutate({ uuid: c.uuid, keep: 'winner' })}>
            Keep {c.winner_device} version
          </Button>
          <Button variant="outlined" disabled={resolve.isPending} onClick={() => resolve.mutate({ uuid: c.uuid, keep: 'loser' })}>
            Keep {c.loser_device} version
          </Button>
        </Stack>
      </CardContent>
    </Card>
  );
};

export const SyncSettings = () => {
  const { data: s } = useSyncStatus();
  const [confirmOut, setConfirmOut] = useState(false);
  const { data: conflicts = [] } = useQuery({
    queryKey: ['sync-conflicts', s?.conflicts ?? 0],
    queryFn: ({ signal }) => fetchSyncConflicts({ signal }),
    enabled: !!s?.enabled,
  });
  const now = useAction(syncNow, 'Synced', 'Sync failed');
  const signIn = useAction(startDeviceSignIn, null, 'Cannot start Google sign-in');
  const signOut = useAction(syncSignOut, 'Signed out', 'Cannot sign out');

  if (s && !s.enabled) {
    return null; // sync is off on this instance: nothing to show
  }

  const code = s?.device_sign;
  return (
    <Grid size={12} container spacing={1}>
      <Grid size={{ xs: 12, md: 5 }}>
        <Card variant="outlined">
          <CardContent>
            <CardHeader title="Cloud sync" />
            {s?.signed_in ? (
              <Stack spacing={1}>
                <Typography>Signed in as {s.email} ({s.device_name})</Typography>
                <Typography variant="body2">Last sync: {age(s.last_sync)}</Typography>
                <Typography variant="body2">Waiting to upload: {s.pending}</Typography>
                {s.last_error && <Typography variant="body2" color="error">Last problem: {s.last_error}</Typography>}
                {s.oversize?.length > 0 && (
                  <Typography variant="body2" color="error">Too big for the cloud, kept here only: {s.oversize.length} record(s)</Typography>
                )}
                <Stack direction="row" spacing={1}>
                  <Button variant="contained" disabled={now.isPending} onClick={() => now.mutate()}>Sync now</Button>
                  <Button variant="outlined" onClick={() => setConfirmOut(true)}>Sign out</Button>
                </Stack>
              </Stack>
            ) : code ? (
              <Stack spacing={1}>
                <Typography>
                  On your phone or computer open <Link href={code.verification_url} target="_blank" rel="noopener noreferrer">{code.verification_url}</Link> and
                  enter this code:
                </Typography>
                <Typography variant="h4" sx={{ fontFamily: 'monospace', letterSpacing: 2 }}>{code.user_code}</Typography>
                <Typography variant="body2" color="text.secondary">This page updates by itself once you have signed in.</Typography>
              </Stack>
            ) : (
              <Stack spacing={1}>
                <Typography>
                  Sign in with the same Google account as the Android app to keep both logbooks in step through the cloud.
                </Typography>
                <Box>
                  <Button variant="contained" disabled={!s?.can_device_sign_in || signIn.isPending} onClick={() => signIn.mutate()}>
                    Sign in with Google
                  </Button>
                </Box>
                {s && !s.can_device_sign_in && (
                  <Typography variant="body2" color="error">The Google sign-in client is missing from the sync settings.</Typography>
                )}
              </Stack>
            )}
          </CardContent>
        </Card>
      </Grid>
      <Grid size={{ xs: 12, md: 7 }}>
        {conflicts.length > 0 && <Typography variant="h6" sx={{ mb: 1 }}>Conflicts</Typography>}
        {conflicts.map((c) => <ConflictCard key={c.uuid} c={c} />)}
      </Grid>

      <Dialog open={confirmOut} onClose={() => setConfirmOut(false)}>
        <DialogTitle>Sign out</DialogTitle>
        <DialogContent>
          Flights stay here. Changes made while signed out go to the cloud after the next sign-in.
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setConfirmOut(false)}>Cancel</Button>
          <Button onClick={() => { setConfirmOut(false); signOut.mutate(); }}>Sign out</Button>
        </DialogActions>
      </Dialog>
    </Grid>
  );
};

export default SyncSettings;
