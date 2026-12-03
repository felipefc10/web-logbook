import { useCallback, useMemo, useState } from "react";
import { useNavigate } from "react-router-dom";
import { useMutation } from "@tanstack/react-query";
// MUI UI elements
import Tooltip from "@mui/material/Tooltip";
import IconButton from "@mui/material/IconButton";
import Button from "@mui/material/Button";
import Dialog from "@mui/material/Dialog";
import DialogActions from "@mui/material/DialogActions";
import DialogContent from "@mui/material/DialogContent";
import DialogTitle from "@mui/material/DialogTitle";
// MUI Icons
import SaveOutlinedIcon from '@mui/icons-material/SaveOutlined';
// Custom
import { createFlightRecord, updateFlightRecord } from "../../../util/http/logbook";
import { useErrorNotification, useSuccessNotification } from "../../../hooks/useAppNotifications";
import { queryClient } from "../../../util/http/http";
import useCustomFields from "../../../hooks/useCustomFields";
import { copyPersonsFlightRecord } from "../../../util/http/person";
import { useFlightChecks } from "../FlightChecks";

export const SaveFlightRecordButton = ({ flight, handleChange }) => {
  const navigate = useNavigate();
  const { customFields } = useCustomFields();

  const { mutateAsync: copyPersons } = useMutation({
    mutationFn: ({ fromUuid, toUuid }) => copyPersonsFlightRecord({ fromUuid, toUuid }),
  });

  const { mutateAsync: saveFlightRecord, isError, error, isSuccess, isPending } = useMutation({
    mutationFn: ({ flight }) =>
      flight.uuid === "new"
        ? createFlightRecord({ flight })
        : updateFlightRecord({ flight }),
    onSuccess: async ({ data }, { flight }) => {
      const uuid = flight.uuid === "new" ? data : flight.uuid;

      if (flight.uuid === "new" && flight.copy_persons) {
        await copyPersons({ fromUuid: flight.copy_persons, toUuid: uuid });
      }

      if (flight.uuid === "new") {
        handleChange("uuid", uuid);
        navigate(`/logbook/${uuid}`);
      }

      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ["flight", uuid] }),
        queryClient.invalidateQueries({ queryKey: ["logbook"] }),
        queryClient.invalidateQueries({ queryKey: ["currency"] }),
        queryClient.invalidateQueries({ queryKey: ["aircrafts"] }),
        queryClient.invalidateQueries({ queryKey: ["models-categories"] }),
      ]);
    },
  });
  useErrorNotification({ isError, error, fallbackMessage: 'Failed to save flight record' });
  useSuccessNotification({ isSuccess, message: 'Flight record saved' });

  const allowedUUIDs = useMemo(() => new Set((customFields || []).map((cf) => cf.uuid)), [customFields]);
  // Fork addition: times that don't add up are confirmed before saving.
  const issues = useFlightChecks(flight);
  const [confirming, setConfirming] = useState(false);
  const save = useCallback(() => {
    const sanitisedCustomFields = Object.fromEntries(
      Object.entries(flight.custom_fields ?? {}).filter(([key]) => allowedUUIDs.has(key))
    );

    saveFlightRecord({ flight: { ...flight, custom_fields: sanitisedCustomFields } });
  }, [saveFlightRecord, flight, allowedUUIDs]);
  const handleClick = useCallback(() => {
    if (issues.length > 0) setConfirming(true);
    else save();
  }, [issues, save]);

  return (
    <>
      <Tooltip title="Save flight record">
        <IconButton size="small" onClick={handleClick} disabled={isPending}>
          <SaveOutlinedIcon />
        </IconButton>
      </Tooltip>
      <Dialog open={confirming} onClose={() => setConfirming(false)}>
        <DialogTitle>Times don't add up</DialogTitle>
        <DialogContent>
          {issues.map((i) => <div key={i.code}>{i.message}</div>)}
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setConfirming(false)}>Fix them</Button>
          <Button onClick={() => { setConfirming(false); save(); }}>Save anyway</Button>
        </DialogActions>
      </Dialog>
    </>
  );
}

export default SaveFlightRecordButton;