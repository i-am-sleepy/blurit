import torch,shutil
from ultralytics import YOLO
y=YOLO('yolov8n-oiv7.pt');m=y.model;h=m.model[-1]
keep=[next(i for i,n in m.names.items() if n==k) for k in ['Person','Woman','Girl','Man','Boy']]
for s in h.cv3:
    c=s[-1];n=torch.nn.Conv2d(c.in_channels,5,1)
    n.weight.data=c.weight.data[keep].clone();n.bias.data=c.bias.data[keep].clone();s[-1]=n
h.nc=5;h.no=5+h.reg_max*4;m.names={i:str(i) for i in range(5)}
shutil.move(y.export(format='onnx',imgsz=[576,256],simplify=True,opset=17),'app/src/main/assets/det.onnx')
