import torch,shutil
from ultralytics import YOLO
y=YOLO('yolo11n.pt');m=y.model;h=m.model[-1]
keep=[0]  # person
for s in h.cv3:
    c=s[-1];n=torch.nn.Conv2d(c.in_channels,1,1)
    n.weight.data=c.weight.data[keep].clone();n.bias.data=c.bias.data[keep].clone();s[-1]=n
h.nc=1;h.no=1+h.reg_max*4;m.names={i:str(i) for i in range(1)}
shutil.move(y.export(format='onnx',imgsz=[576,256],simplify=True,dynamic=True,opset=17),'app/src/main/assets/det.onnx')
