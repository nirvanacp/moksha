import { useLayoutEffect } from "react";
import { createRoot } from "react-dom/client";
import type { Hacklet } from "hacklet/sdk";
import { HackletProvider, ScreenStack } from "hacklet/sdk/react";
import type { Renderer } from "../view/renderer";
import { Home } from "../screens/home";
import { DataContext } from "./data";

/** Each screen id's component. A URL without a route shows the website itself, so only routed screens render. */
const SCREENS = { home: Home };

/** Report the first painted frame without waiting for a network response. */
function Ready({ hacklet }: { hacklet: Hacklet }) {
  useLayoutEffect(() => {
    let frame = requestAnimationFrame(() => { frame = requestAnimationFrame(() => hacklet.ready()); });
    return () => cancelAnimationFrame(frame);
  }, [hacklet]);
  return null;
}

/** The React renderer. The stack keeps the screens under the front one mounted and animates push, pop and tab changes. */
export const render: Renderer = (root, { hacklet, router, data }) => {
  const app = createRoot(root);
  app.render(
    <HackletProvider hacklet={hacklet} router={router}>
      <DataContext.Provider value={data}>
        <ScreenStack screens={SCREENS} />
        <Ready hacklet={hacklet} />
      </DataContext.Provider>
    </HackletProvider>,
  );
  return () => app.unmount();
};
