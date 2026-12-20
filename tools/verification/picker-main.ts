import { connect } from "@moksha/web";

async function start() {
  const client = await connect();
  const status = document.createElement("h2");
  const button = document.createElement("button");
  const pick = () => client.files.pick({ accept: ["text/plain"] });
  async function denied() {
    try {
      await pick();
      return false;
    } catch (error) {
      return (error as { code?: string }).code === "USER_ACTION_REQUIRED";
    }
  }
  button.textContent = "Choose document";
  document.getElementById("root")!.append(status, button);
  client.ready();
  status.textContent = await denied() ? "Automatic request blocked" : "Unexpected result";
  button.onclick = async () => {
    status.textContent = "Choosing";
    const files = await pick();
    status.textContent = files.length === 0 && await denied() ? "Reuse blocked" : "Unexpected result";
  };
}

void start();
