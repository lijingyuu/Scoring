import {
	createSSRApp
} from "vue";
// #ifdef H5
import "./pages/scoreboard/browser-back";
// #endif
import App from "./App.vue";
export function createApp() {
	const app = createSSRApp(App);
	return {
		app,
	};
}
