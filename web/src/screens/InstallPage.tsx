import { saveBrowserOk } from "../storage";

/** Opened in the browser without an account: how to add the app to the home screen, where it then joins. */
export function InstallPage({ onContinue }: { onContinue: () => void }) {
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
