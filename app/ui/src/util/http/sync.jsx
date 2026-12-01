// Cloud sync (fork addition): requests for /api/sync, see app/cloudsync.go.
import { handleFetch } from './http';
import { API_URL } from '../../constants/constants';
import { getAuthToken } from '../auth';

const request = (path, method, errorMessage, { signal, body } = {}) => handleFetch(`${API_URL}/sync/${path}`, {
  method,
  headers: { 'Authorization': `Bearer ${getAuthToken()}`, 'Content-Type': 'application/json' },
  body: body ? JSON.stringify(body) : undefined,
  signal,
}, errorMessage);

export const fetchSyncStatus = ({ signal }) => request('status', 'GET', 'Cannot fetch sync status', { signal });
export const fetchSyncConflicts = ({ signal }) => request('conflicts', 'GET', 'Cannot fetch conflicts', { signal });
export const startDeviceSignIn = () => request('device-signin', 'POST', 'Cannot start Google sign-in');
export const syncSignOut = () => request('signout', 'POST', 'Cannot sign out');
export const syncNow = () => request('now', 'POST', 'Sync failed');
export const resolveConflict = ({ uuid, keep }) => request(`conflicts/${uuid}`, 'POST', 'Cannot resolve conflict', { body: { keep } });
