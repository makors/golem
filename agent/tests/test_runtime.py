"""Run the live checks with GOLEM_LIVE_TESTS=1 on an idle local player."""
import json
import os
import unittest
from contextlib import asynccontextmanager

from mcp import ClientSession, StdioServerParameters
from mcp.client.stdio import stdio_client

from mca_agent.mcp_server import ROOT


class RuntimeTests(unittest.IsolatedAsyncioTestCase):
    @asynccontextmanager
    async def session(self):
        cmd, args = str(ROOT / "mca"), ["mcp"]
        if os.name == "nt":
            # Stdio clients need an executable, not a PowerShell or cmd script.
            cmd = "uv"
            args = ["run", "--quiet", "--python", "3.12", "--script", str(ROOT / "server/desktop.py"), "mcp"]
        params = StdioServerParameters(command=cmd, args=args, env={
            "MCA_CLIENT_PORT": os.getenv("MCA_CLIENT_PORT", "25581"),
            "MCA_DESKTOP": os.getenv("MCA_DESKTOP", ""),
            "MCA_RUN": os.getenv("MCA_RUN", str(ROOT / "run")),
        })
        async with stdio_client(params) as streams, ClientSession(*streams) as client:
            self.client = client
            await client.initialize()
            yield

    async def tool(self, name, **args):
        reply = await self.client.call_tool(name, args)
        self.assertFalse(reply.is_error, reply.content[0].text)
        return json.loads(reply.content[0].text)

    async def test_interface(self):
        async with self.session():
            tools = (await self.client.list_tools()).tools
            self.assertEqual({t.name for t in tools}, {"observe", "run", "wait", "stop", "skills", "docs"})

    @unittest.skipUnless(os.getenv("GOLEM_LIVE_TESTS") == "1", "needs an idle Minecraft client")
    async def test_live(self):
        async with self.session():
            state = await self.tool("observe")
            self.assertEqual(state["control"], "none")
            self.assertEqual(state["player"], "alive")
            try:
                result = await self.tool("run", source="""
                    local p = self()
                    local flag = false
                    after(2, function() flag = true end)
                    walkTo(p.x,p.y,p.z)
                    sleep(4)
                    if not flag then fail("timer did not run") end
                    done("finished")
                """)
                self.assertEqual(result["result"]["message"], "finished")
                result = await self.tool("run", source='sleep(30); return "awake"', wait_seconds=0)
                self.assertFalse(result["finished"])
                result = await self.tool("wait", wait_seconds=5)
                self.assertEqual(result["result"]["message"], "awake")
                result = await self.tool("run", source="sleep(300)", wait_seconds=0)
                self.assertFalse(result["finished"])
            finally:
                await self.tool("stop")
            self.assertEqual((await self.tool("observe"))["control"], "none")
