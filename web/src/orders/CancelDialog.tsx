import { useMutation } from '@tanstack/react-query';
import { useState } from 'react';
import { answer, AnswerLost, type Order, reason } from '../api/client';
import { useConsole } from '../app/console';
import { Dialog } from '../ui/Dialog';

interface Props {
  order: Order;
  onClose: (done: boolean) => void;
}

export function CancelDialog({ order, onClose }: Props) {
  const { api, live } = useConsole();
  const [text, setText] = useState('');
  const written = text.trim();
  const cancel = useMutation({
    mutationFn: () =>
      live.ask(order.id, () =>
        answer(
          api.POST('/v1/orders/{id}/cancel', {
            params: { path: { id: order.id } },
            body: { reason: written },
          }),
        ),
      ),
    onSuccess: () => {
      onClose(true);
    },
  });
  const who = order.courierId;
  return (
    <Dialog
      titleId="cancel"
      locked={cancel.isPending}
      onDismiss={() => {
        onClose(false);
      }}
    >
      <h2 id="cancel">Cancel #{order.id}?</h2>
      <p className="dialog-text">
        {who === null
          ? 'Nobody will bring it.'
          : order.state === 'OFFERED'
            ? `${who}’s offer is withdrawn, and nobody will bring it.`
            : `${who} loses the order, and nobody will bring it.`}{' '}
        This cannot be undone.
      </p>
      <label className="override-label" htmlFor="reason">
        Reason <span className="muted">(required, stays with the order)</span>
      </label>
      <textarea
        id="reason"
        rows={2}
        maxLength={500}
        required
        value={text}
        disabled={cancel.isPending}
        onChange={(event) => {
          setText(event.target.value);
        }}
      />
      <div role="alert">
        {cancel.isError && (
          <p className="dialog-warning">
            <b>{cancel.error instanceof AnswerLost ? 'No answer from the server.' : 'Not cancelled.'}</b>{' '}
            {cancel.error instanceof AnswerLost
              ? 'Nobody knows whether it was cancelled. You can safely try again.'
              : reason(cancel.error)}
          </p>
        )}
      </div>
      <div className="dialog-buttons">
        <button
          type="button"
          className="button"
          disabled={cancel.isPending}
          onClick={() => {
            onClose(false);
          }}
        >
          Keep it
        </button>
        <button
          type="button"
          className="button danger"
          disabled={cancel.isPending || written === ''}
          onClick={() => {
            cancel.mutate();
          }}
        >
          {cancel.isPending ? 'Cancelling' : `Cancel #${order.id}`}
        </button>
      </div>
    </Dialog>
  );
}
