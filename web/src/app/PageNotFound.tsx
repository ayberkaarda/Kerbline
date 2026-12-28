import { Link } from 'react-router';
import { Message } from '../ui/Message';
import { useTitle } from './console';

export function PageNotFound() {
  useTitle('Nothing here');
  return (
    <main id="main">
      <Message title="There is nothing here">
        <p>The address does not lead to a page of the console.</p>
        <Link to="/" className="button">
          Back to live
        </Link>
      </Message>
    </main>
  );
}

export function PageCrashed() {
  return (
    <main>
      <Message title="Something went wrong in the console">
        <p>Nothing was changed on the server. Reload the page to go on.</p>
        <button
          type="button"
          className="button"
          onClick={() => {
            window.location.reload();
          }}
        >
          Reload
        </button>
      </Message>
    </main>
  );
}

/** Not even the settings arrived. */
export function StartFailed() {
  return (
    <main>
      <Message title="The console could not start">
        <p>The web server did not answer.</p>
        <button
          type="button"
          className="button"
          onClick={() => {
            window.location.reload();
          }}
        >
          Try again
        </button>
      </Message>
    </main>
  );
}
