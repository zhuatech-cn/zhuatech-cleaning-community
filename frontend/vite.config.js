// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import { defineConfig } from "vite";

export default defineConfig({
  plugins: [
    {
      name: "local-wind-fonts",
      enforce: "pre",
      transform(code, id) {
        if (!id.endsWith("/vendor/aliyun-wind.css")) return;
        return code
          .replace(/@font-face\s*\{[^}]*\}/g, (block) => {
            if (block.includes("font-family: WindIcon"))
              return '@font-face{font-family:WindIcon;src:url(/fonts/aliyun-wind-icons.woff2) format("woff2");font-display:swap}';
            if (block.includes("font-family: NextIcon"))
              return '@font-face{font-family:NextIcon;src:url(/fonts/aliyun-wind.woff2) format("woff2");font-display:swap}';
            return "";
          })
          .replace(
            /font-family:\s*Roboto,/g,
            "font-family: -apple-system, BlinkMacSystemFont,",
          );
      },
    },
  ],
  css: { lightningcss: { errorRecovery: true } },
  build: { chunkSizeWarningLimit: 1600 },
});
