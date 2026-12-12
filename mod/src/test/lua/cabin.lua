-- Deterministic tick harness. Minecraft integration separately checks reach and actual clicks.
local build = dofile("mod/src/main/resources/golem/cabin.lua")
local world,stock={},{}
local tick,result,placements=nil,nil,0
local p={health=20}
local function key(x,y,z) return x..","..y..","..z end
local function moveTo(x,y,z)
  p.bx,p.by,p.bz=x,y,z
  p.x,p.y,p.z=x+0.5,y,z+0.5
  return true
end
moveTo(-2,1,1)
function self() return p end
function onTick(fn) tick=fn end
function onJobDone() end
function onHurt() end
function busy() return false end
function log() end
function count(item) return stock[item] or 0 end
function done(msg) result="done "..msg; error("end") end
function fail(msg) result="fail "..msg; error("end") end
function blockInfo(b) return world[key(b.x,b.y,b.z)] or {block=b.y<0 and "stone" or "air"} end
function canReach(b)
  return (b.x-p.bx)^2+(b.z-p.bz)^2+(b.y-p.y-1)^2<=16
end
function standable(x,y,z)
  return (y==0 or world[key(x,y-1,z)]) and not world[key(x,y,z)] and not world[key(x,y+1,z)]
end
function walkTo(x,y,z) return moveTo(x,y,z) end
function place(b,item)
  local k=key(b.x,b.y,b.z)
  assert(not world[k] and stock[item]>0,k)
  if b.y>0 and not (world[key(b.x,b.y-1,b.z)] or world[key(b.x-1,b.y,b.z)] or world[key(b.x+1,b.y,b.z)]
     or world[key(b.x,b.y,b.z-1)] or world[key(b.x,b.y,b.z+1)]) then return nil,"unsupported" end
  placements=placements+1
  stock[item]=stock[item]-1
  world[k]={block=item}
  if item:match("_stairs$") then
    world[k].half="bottom"
    world[k].facing=p.bx<b.x and "east" or "west"
  elseif item:match("_door$") then
    world[k].half="lower"
    world[k].facing=p.bx<b.x and "east" or "west"
    world[key(b.x,b.y+1,b.z)]={block=item,half="upper"}
  end
  return true
end
function mine(b)
  local k=key(b.x,b.y,b.z)
  assert(world[k].block=="dirt")
  world[k]=nil
  return true
end
local function run(o)
  result=nil
  build(o)
  for _=1,25000 do
    local ok,why=pcall(tick)
    if result then print(result); return result end
    assert(ok,why)
  end
  error("timeout")
end
local o={blueprint="cabin",origin={0,0,0},ramp=true,preview=true}
assert(run(o):find("glass=6") and placements==0)
o.preview=false
assert(run(o):find("fail supply") and placements==0)
world["0,0,0"]={block="chest"}
assert(run(o):find("blocked=1") and placements==0)
world["0,0,0"]=nil
for _,item in ipairs({"cobblestone","oak_log","oak_planks","glass","oak_door","spruce_stairs","dirt"}) do stock[item]=500 end
assert(run(o):find("^done"))
assert(not world["-1,4,-1"])
local built=placements
assert(run(o):find("^done") and placements==built)
world["0,0,0"]=nil
assert(run(o):find("^done") and world["0,0,0"].block=="cobblestone")
world["0,5,0"].facing="west"
assert(run(o):find("wrong stair orientation"))

-- Smaller cabin, supplies from a chest plus one log from the selected grove.
world,stock={},{}
local chest={cobblestone=25,glass=6,birch_log=100,spruce_log=50,dirt=15}
local harvested=0
function openContainer() return true end
function closeContainer() return true end
function containerTake(item,n)
  local take=math.min(n,chest[item] or 0)
  stock[item]=count(item)+take
  chest[item]=(chest[item] or 0)-take
end
function items() return {} end
function findBlocks() return {{x=8,y=2,z=0},{x=12,y=2,z=0}} end
function blockAt(b) return blockInfo(b).block end
world["8,2,0"]={block="oak_log"}
world["12,2,0"]={block="oak_log"}
local removeDirt=mine
function mine(b)
  if b.x~=8 then return removeDirt(b) end
  stock.oak_log=count("oak_log")+1
  harvested=harvested+1
  world["8,2,0"]=nil
  return true
end
function walkNear(b) return moveTo(b.x-1,b.y,b.z) end
function craft(item,n)
  local wood=item:match("^(%w+)_")
  local planks=item:match("_planks$")
  local input=wood..(planks and "_log" or "_planks")
  local batch=item:match("_door$") and 3 or 4
  local rounds=math.ceil(n/batch)
  stock[input]=count(input)-rounds*(planks and 1 or 6)
  assert(stock[input]>=0,input)
  stock[item]=count(item)+rounds*batch
  return true
end
chest.oak_log=11
moveTo(0,1,0)
assert(run({origin={0,0,0},blueprint="cabin",width=5,depth=5,supply={-2,0,1},
  grove={5,2,0},crafting_table={-2,0,2},materials={walls="birch_planks",door="birch_door"}}):find("^done"))
assert(harvested==1 and world["12,2,0"] and world["1,1,0"].block=="birch_planks")
print("Cabin tests passed")
