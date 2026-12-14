// My devices in the settings (concept rules 22 to 24): the list with "This device" first, signing out another device,
// and "Add a device" with a one-time code, its QR code and how long it still works.
import { useEffect, useMemo, useState } from "preact/hooks";
import { encode } from "uqr";
import { api, ApiError } from "../api";
import { groupCode } from "../device";
import { deviceLine, localExpiry, sortDevices } from "../deviceList";
import { formatDuration } from "../format";
import { useEscape } from "../keys";
import type { DeviceDto, PairingCodeDto } from "../types";

export type DevicesState = { kind: "loading" } | { kind: "failed" } | { kind: "loaded"; devices: DeviceDto[] };

/** The list of my devices with Sign out on the others, and "Add a device". */
export function DevicesCard({
  state,
  onRetry,
  onSignOut,
  onAdd,
}: {
  state: DevicesState;
  onRetry: () => void;
  onSignOut: (d: DeviceDto) => void;
  onAdd: () => void;
}) {
  return (
    <section class="card list">
      {state.kind === "loading" ? (
        <div class="list-row">
          <span class="grow secondary">Loading your devices…</span>
        </div>
      ) : null}
      {state.kind === "failed" ? (
        <div class="list-row">
          <span class="grow secondary">Your devices could not be loaded.</span>
          <button class="text-button" onClick={onRetry}>
            Try again
          </button>
        </div>
      ) : null}
      {state.kind === "loaded"
        ? sortDevices(state.devices).map((d) => (
            <div key={d.id} class="list-row">
              <span class="grow">
                <strong class="device-label">{d.label}</strong>
                <span class="secondary small">{deviceLine(d)}</span>
              </span>
              {d.current ? null : (
                <button class="text-button" onClick={() => onSignOut(d)} aria-label={`Sign out ${d.label}`}>
                  Sign out
                </button>
              )}
            </div>
          ))
        : null}
      <button class="list-row" onClick={onAdd}>
        <span class="grow">
          <strong class="action-text">Add a device</strong>
          <span class="secondary small">Play on another phone or computer as yourself</span>
        </span>
      </button>
    </section>
  );
}

/** "Sign out Pixel 8?": signs that device out; the devices left come back. */
export function SignOutDeviceSheet({
  device,
  onCancel,
  onDone,
}: {
  device: DeviceDto;
  onCancel: () => void;
  onDone: (devices: DeviceDto[] | null) => void;
}) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  useEscape(onCancel);

  const signOut = async () => {
    setBusy(true);
    setError(null);
    try {
      onDone(await api.revokeDevice(device.id));
    } catch (e) {
      // Signed out meanwhile (from another device): the list is read again
      if (e instanceof ApiError && e.code === "no_device") onDone(null);
      else setError("It could not be signed out. Try again when online.");
    } finally {
      setBusy(false);
    }
  };

  return (
    <div class="sheet-backdrop">
      <div class="sheet" role="alertdialog" aria-label={`Sign out ${device.label}?`}>
        <h2>Sign out {device.label}?</h2>
        <p>It shows First start again and can join with a new code.</p>
        {error ? (
          <p class="field-error" role="alert">
            {error}
          </p>
        ) : null}
        <div class="sheet-actions">
          <button class="secondary-button" onClick={onCancel}>
            Cancel
          </button>
          <button class="danger-button" disabled={busy} onClick={() => void signOut()}>
            {busy ? "Signing out…" : "Sign out"}
          </button>
        </div>
      </div>
    </div>
  );
}

/** A QR code of [text] as SVG, dark modules in ink on white with a quiet zone. */
export function QrCode({ text, size = 200 }: { text: string; size?: number }) {
  const { n, d } = useMemo(() => {
    const qr = encode(text, { ecc: "M", border: 2 });
    let path = "";
    qr.data.forEach((row, y) =>
      row.forEach((dark, x) => {
        if (dark) path += `M${x} ${y}h1v1h-1z`;
      }),
    );
    return { n: qr.data.length, d: path };
  }, [text]);
  return (
    <svg
      class="qr"
      width={size}
      height={size}
      viewBox={`0 0 ${n} ${n}`}
      shape-rendering="crispEdges"
      role="img"
      aria-label="QR code of the link with the code"
    >
      <rect width={n} height={n} fill="#fff" />
      <path d={d} fill="#1b2440" />
    </svg>
  );
}

type CodeState = { kind: "making" } | { kind: "failed" } | { kind: "shown"; code: PairingCodeDto; untilMs: number };

/** "Add a device": a one-time code, grouped and big, its QR code, and how long it still works. */
export function AddDeviceSheet({ onClose }: { onClose: () => void }) {
  const [state, setState] = useState<CodeState>({ kind: "making" });
  const [now, setNow] = useState(Date.now);
  useEscape(onClose);

  const make = async () => {
    setState({ kind: "making" });
    try {
      const code = await api.newPairingCode();
      const at = Date.now();
      setNow(at);
      setState({ kind: "shown", code, untilMs: localExpiry(code, at) });
    } catch {
      setState({ kind: "failed" });
    }
  };

  useEffect(() => {
    void make();
    const timer = setInterval(() => setNow(Date.now()), 1000);
    return () => clearInterval(timer);
  }, []);

  const origin = location.origin;
  const left = state.kind === "shown" ? state.untilMs - now : 0;
  const expired = state.kind === "shown" && left <= 0;

  return (
    <div class="sheet-backdrop">
      <div class="sheet add-device" role="dialog" aria-label="Add a device">
        <h2>Add a device</h2>
        {state.kind === "making" ? <p class="secondary">Making a code…</p> : null}
        {state.kind === "failed" ? (
          <p class="field-error" role="alert">
            No code: the server can't be reached. Try again when online.
          </p>
        ) : null}
        {state.kind === "shown" ? (
          <>
            <p class={`pair-code${expired ? " pair-code-expired" : ""}`} aria-label={`Code ${state.code.code}`}>
              {groupCode(state.code.code)}
            </p>
            <p class={expired ? "field-error" : "secondary pair-countdown"} role={expired ? "alert" : undefined}>
              {expired ? "This code has expired. Make a new one." : `Works for ${formatDuration(left)} more`}
            </p>
            {expired ? null : <QrCode text={`${origin}/#pair=${state.code.code}`} />}
          </>
        ) : null}
        <p>
          On the other device open <strong class="origin">{origin}</strong> (or scan the code) and choose{" "}
          <strong>I already play</strong>. The code works once, for 10 minutes.
        </p>
        <div class="sheet-actions">
          <button class="secondary-button" disabled={state.kind === "making"} onClick={() => void make()}>
            New code
          </button>
          <button class="primary-button" onClick={onClose}>
            Done
          </button>
        </div>
      </div>
    </div>
  );
}
