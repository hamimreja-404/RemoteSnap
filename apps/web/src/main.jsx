import React, { useEffect, useRef, useState } from 'react';
import { createRoot } from 'react-dom/client';
import logo from '../../../assets/brand/remotesnap-mark.png';
import { useRemote } from './useRemote';
import './styles.css';

const statuses = {
  join: 'Enter the code from the tripod phone.',
  connecting: 'Connecting…',
  approval: 'Approve on the tripod phone.',
  opening: 'Opening Samsung Camera…',
  ready: 'Ready to shoot',
  busy: 'Taking photo…',
  ended: 'Start a new session on the tripod phone.',
};

const primary =
  'min-h-12 rounded-xl bg-[#195C8E] px-4 py-2 font-semibold text-white hover:bg-[#164764] disabled:opacity-50';

function Remote() {
  const {
    phase,
    notice,
    join,
    takePhoto,
    end,
    previewStatus,
    stream,
    countdown,
  } = useRemote();
  const [code, setCode] = useState('');
  const [timer, setTimer] = useState(false);
  const joining = phase === 'join' || phase === 'ended';

  function goBack() {
    end();
    setCode('');
    setTimer(false);
  }

  return (
    <main className="remote mx-auto flex max-w-[480px] flex-col gap-3 px-4 text-[#142333]">
      <header className="grid grid-cols-[1fr_auto_1fr] items-center">
        <div>
          {!joining && (
            <button
              type="button"
              className="flex min-h-11 items-center gap-1.5 px-1 text-sm font-semibold text-[#195C8E]"
              onClick={goBack}
            >
              <span aria-hidden="true" className="icon-back" /> Back
            </button>
          )}
        </div>
        <h1 className="flex items-center text-xl font-bold tracking-tight">
          <img alt="" src={logo} width="48" height="48" />
          RemoteSnap
        </h1>
      </header>

      {joining ? (
        <section
          className="my-auto rounded-[18px] border border-[#DCE3E8] bg-white p-4"
          aria-labelledby="pair-title"
        >
          <h2 id="pair-title" className="text-xl font-bold">
            Pair with tripod phone
          </h2>
          <p role="status" className="mt-1 mb-3 text-sm text-[#4E6172]">
            {notice || statuses[phase]}
          </p>
          <form
            className="grid gap-2"
            onSubmit={event => {
              event.preventDefault();
              setTimer(false);
              join(code);
            }}
          >
            <label className="text-sm font-semibold" htmlFor="code">
              Pairing code
            </label>
            <input
              id="code"
              inputMode="numeric"
              autoComplete="off"
              value={code}
              onChange={event =>
                setCode(event.target.value.replace(/[^0-9]/g, '').slice(0, 6))
              }
              className="min-h-12 rounded-xl border border-[#DCE3E8] bg-[#F4F6F8] px-3 text-base tracking-widest"
            />
            <button className={primary} disabled={code.length !== 6}>
              Pair phone
            </button>
          </form>
        </section>
      ) : (
        <section
          className="flex min-h-0 flex-1 flex-col gap-3"
          aria-label="Remote Shutter"
        >
          <Preview
            status={previewStatus}
            stream={stream}
            countdown={countdown}
          />
          <p
            role="status"
            className="min-h-5 text-center text-sm text-[#4E6172]"
          >
            {countdown
              ? 'Photo in ' +
                countdown +
                (countdown === 1 ? ' second' : ' seconds')
              : notice || statuses[phase]}
          </p>
          <div className="grid grid-cols-[auto_1fr] gap-2">
            <button
              type="button"
              className="flex min-h-12 items-center justify-center gap-2 rounded-xl border border-[#DCE3E8] bg-white px-3 text-sm font-semibold text-[#195C8E] aria-pressed:border-[#195C8E] aria-pressed:bg-[#ECF3F8] disabled:opacity-50"
              aria-pressed={timer}
              disabled={phase !== 'ready'}
              onClick={() => setTimer(value => !value)}
            >
              <span aria-hidden="true" className="icon-timer" /> 3 s timer
            </button>
            <button
              type="button"
              className={primary + ' flex items-center justify-center gap-2'}
              disabled={phase !== 'ready'}
              onClick={() => takePhoto(timer ? 3 : 0)}
            >
              <span aria-hidden="true" className="icon-shutter" /> Take photo
            </button>
          </div>
        </section>
      )}
    </main>
  );
}

function Preview({ status, stream, countdown }) {
  const video = useRef(null);
  const [playing, setPlaying] = useState(false);
  const enabled = !['off', 'unavailable', 'stopped'].includes(status);

  useEffect(() => {
    const element = video.current;
    setPlaying(false);
    if (element && stream) {
      element.srcObject = stream;
      element.play().catch(() => {});
      return () => {
        element.srcObject = null;
      };
    }
  }, [enabled, stream]);

  const notice =
    {
      off: 'Preview off',
      unavailable: 'Preview unavailable',
      stopped: 'Preview stopped',
    }[status] || 'Connecting preview…';

  return (
    <div className="relative grid min-h-0 flex-1 place-items-center overflow-hidden rounded-[18px] border border-[#DCE3E8] bg-white">
      {enabled && (
        <video
          ref={video}
          aria-label="Live camera preview"
          playsInline
          autoPlay
          muted
          onPlaying={() => setPlaying(true)}
          className="absolute inset-0 h-full w-full bg-[#142333] object-contain"
        />
      )}
      {(!enabled || !playing) && !countdown && (
        <p
          className="relative rounded-lg bg-white px-3 py-2 text-center text-sm text-[#4E6172]"
          role="status"
        >
          {notice}
        </p>
      )}
      {countdown && (
        <span
          aria-hidden="true"
          className="relative grid size-20 place-items-center rounded-full border-2 border-[#287CB6] bg-white text-4xl font-bold tabular-nums"
        >
          {countdown}
        </span>
      )}
    </div>
  );
}

createRoot(document.getElementById('root')).render(<Remote />);
