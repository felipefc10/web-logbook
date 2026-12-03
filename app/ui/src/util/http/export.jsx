import { handleFetch } from './http';
import { API_URL } from '../../constants/constants';
import { getAuthToken } from '../auth';

// selection (fork addition): { uuids, carry_totals } exports only those flights.
export const fetchExport = async (format, selection = null) => {
  const url = `${API_URL}/export/${format}`;
  const options = {
    method: 'GET',
    headers: { 'Authorization': `Bearer ${getAuthToken()}` },
  };
  if (selection) {
    options.method = 'POST';
    options.headers['Content-Type'] = 'application/json';
    options.body = JSON.stringify(selection);
  }
  const blob = await handleFetch(url, options, 'Cannot export logbook data', false);
  return blob;
}

export const uploadCustomTitle = async ({ payload }) => {
  const url = `${API_URL}/export/custom-title`;
  const options = {
    method: 'POST',
    headers: { 'Authorization': `Bearer ${getAuthToken()}` },
    body: payload,
  };
  return await handleFetch(url, options, 'Cannot upload custom title', false);
}