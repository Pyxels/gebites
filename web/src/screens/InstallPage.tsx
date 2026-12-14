import { groupCode } from "../device";
import { saveBrowserOk } from "../storage";

/**
 * Opened in Safari on an iPhone or iPad without an account: how to add the app to the home screen, where it then
 * joins. Opened from a pairing link, the code shows here: the home screen app keeps its own storage, so it is typed
 * there again.
 */
export function InstallPage({ pairCode, onContinue }: { pairCode: string | null; onContinue: () => void }) {
  return (
    <div class="page center-page">
      <img class="app-icon" src="/apple-touch-icon.png" alt="" width={88} height={88} />
      <h1>Add gebites to your Home Screen</h1>
      <div class="card install-steps">
        <p>
          Tap <strong>Share</strong>, then <strong>Add to Home Screen</strong>.
        </p>
        <p class="secondary">
          Open gebites from there and join. The Home Screen app keeps its own account, apart from the browser.
        </p>
        {pairCode ? (
          <p>
            Then choose <strong>I already play</strong> and type this code:{" "}
            <strong class="pair-code-inline">{groupCode(pairCode)}</strong>
          </p>
        ) : null}
      </div>
      <button
        class="link small"
        onClick={() => {
          saveBrowserOk();
          onContinue();
        }}
      >
        Continue in the browser
      </button>
    </div>
  );
}
