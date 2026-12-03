import { useCallback, useState } from 'react';
import { useMutation } from '@tanstack/react-query';
import { ToolbarButton, gridFilteredSortedRowIdsSelector } from '@mui/x-data-grid';
// MUI UI elements
import Tooltip from '@mui/material/Tooltip';
import Checkbox from '@mui/material/Checkbox';
import Divider from '@mui/material/Divider';
import ListSubheader from '@mui/material/ListSubheader';
import Menu from '@mui/material/Menu';
import MenuItem from '@mui/material/MenuItem';
// MUI Icons
import PictureAsPdfOutlinedIcon from '@mui/icons-material/PictureAsPdfOutlined';
// Custom
import { useErrorNotification, useSuccessNotification } from '../../hooks/useAppNotifications';
import { CODEC_JSON, useLocalStorageState } from '../../hooks/useLocalStorageState';
import { fetchExport } from '../../util/http/export';

// apiRef and total (fork addition): with filters on, the flights the table shows can be exported alone.
export const PDFExportButton = ({ apiRef, total = 0 }) => {
  const [anchorEl, setAnchorEl] = useState(null);
  const [shown, setShown] = useState([]);
  const [carryTotals, setCarryTotals] = useLocalStorageState('logbook-pdf-carry-totals', true, { codec: CODEC_JSON });
  const open = Boolean(anchorEl);

  const { mutateAsync: runExport, isPending: isExporting, isError: isExportError, error: exportError } = useMutation({
    mutationFn: async ({ format, selection }) => {
      const blob = await fetchExport(format, selection);
      const url = window.URL.createObjectURL(blob);

      // Create a link and trigger download
      const link = document.createElement('a');
      link.href = url;
      link.download = `logbook-${format}${selection ? '-selection' : ''}.pdf`; // Set a dynamic filename
      link.click();

      // Cleanup
      window.URL.revokeObjectURL(url);
    },
  });
  useErrorNotification({ isError: isExportError, error: exportError, fallbackMessage: 'Failed to export PDF' });
  useSuccessNotification({ isSuccess: isExporting, message: 'PDF Exported successfully' });

  const handleClick = useCallback((event) => {
    // Every row the filters keep, on every page.
    setShown(apiRef?.current ? gridFilteredSortedRowIdsSelector(apiRef) : []);
    setAnchorEl(event.currentTarget);
  }, [apiRef]);
  const handleClose = useCallback(() => { setAnchorEl(null) }, []);

  const handleExport = useCallback(async (format, selection) => {
    await runExport({ format, selection });
    handleClose();
  }, [runExport, handleClose]);

  const filtered = shown.length > 0 && shown.length < total;
  const selection = filtered ? { uuids: shown, carry_totals: carryTotals } : null;

  return (
    <>
      <Tooltip title="PDF Export">
        <ToolbarButton onClick={handleClick} color="default" label='PDF Export'>
          <PictureAsPdfOutlinedIcon />
        </ToolbarButton>
      </Tooltip>
      <Menu
        anchorEl={anchorEl}
        open={open}
        onClose={handleClose}
        anchorOrigin={{ vertical: "bottom", horizontal: "left" }}
        transformOrigin={{ vertical: "top", horizontal: "left" }}
      >
        <MenuItem onClick={() => handleExport("A4")} sx={{ p: 0 }}>
          <PictureAsPdfOutlinedIcon sx={{ m: 1 }} color="action" /> Export PDF A4
        </MenuItem>
        <MenuItem onClick={() => handleExport("A5")} sx={{ p: 0 }}>
          <PictureAsPdfOutlinedIcon sx={{ m: 1 }} color="action" /> Export PDF A5
        </MenuItem>
        {filtered && [
          <Divider key="d" />,
          <ListSubheader key="h" sx={{ lineHeight: 2 }}>{shown.length === 1 ? "Only the flight shown" : `Only the ${shown.length} flights shown`}</ListSubheader>,
          <MenuItem key="a4" onClick={() => handleExport("A4", selection)} sx={{ p: 0 }}>
            <PictureAsPdfOutlinedIcon sx={{ m: 1 }} color="action" /> Shown flights, A4
          </MenuItem>,
          <MenuItem key="a5" onClick={() => handleExport("A5", selection)} sx={{ p: 0 }}>
            <PictureAsPdfOutlinedIcon sx={{ m: 1 }} color="action" /> Shown flights, A5
          </MenuItem>,
          <MenuItem key="carry" onClick={() => setCarryTotals(!carryTotals)} sx={{ p: 0, pr: 1 }}>
            <Checkbox size="small" checked={!!carryTotals} /> Totals start from the earlier flights
          </MenuItem>,
        ]}
      </Menu>
    </>
  )
}

export default PDFExportButton;
