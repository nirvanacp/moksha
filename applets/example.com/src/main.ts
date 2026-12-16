import { connect } from "hacklet/sdk";
import { createRouter } from "hacklet/sdk/router";
import { createAppData } from "./data";
import { decide } from "./data/presentation";
import { ROUTES } from "./routes";
import { render } from "./ui/app";
import "./theme.css";

async function start() {
  const hacklet = await connect();
  const router = createRouter(hacklet, { routes: ROUTES, decide });
  const data = createAppData(hacklet);
  const root = document.getElementById("root") ?? document.body.appendChild(document.createElement("div"));
  const unmount = render(root, { hacklet, router, data });
  hacklet.onRetired(() => {
    unmount();
    data.close();
    router.destroy();
  });
}

void start();
